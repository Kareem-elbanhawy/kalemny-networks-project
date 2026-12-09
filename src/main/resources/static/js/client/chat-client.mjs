/** Networking and message state. This class never reads or changes the DOM. */
export class ChatClient {
  constructor(options = {}) {
    this.fetch = options.fetch || globalThis.fetch.bind(globalThis);
    this.Socket = options.Socket || globalThis.WebSocket;
    this.storage = options.storage || globalThis.localStorage;
    this.origin = options.origin || globalThis.location.origin;
    this.timers = options.timers || globalThis;
    this.random = options.random || Math.random;
    this.newId = options.newId || (() => {
      const bytes = new Uint8Array(16);
      globalThis.crypto.getRandomValues(bytes); // Also works on LAN HTTP origins.
      return Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
    });
    let protocol = 'websocket';
    try { if (this.storage.getItem('link.protocol') === 'http') protocol = 'http'; } catch { }
    this.state = {user:null, conversations:new Map(), messages:new Map(), receipts:new Map(),
      unread:new Map(), pending:[], active:null, cursor:0, connected:false, syncing:true,
      connectionLabel:'Connecting…', protocol};
    this.listeners = new Set();
    this.generation = 0;
    this.requests = new Set();
    this.sending = new Map();
    this.receiptsToSend = new Set();
    this.retryAttempt = 0;
    this.socket = null;
    this.deviceId = this.newId(); // Per-tab identity, distinct from an account or message.
  }

  // Snapshots are read-only by convention. UI changes must use the methods below.
  getSnapshot() { return {...this.state}; }
  subscribe(listener) { this.listeners.add(listener); return () => this.listeners.delete(listener); }
  emit(reason = 'change', message = '') {
    for (const listener of this.listeners) listener(this.getSnapshot(), reason, message);
  }
  connected(value, label) {
    this.state.connected = value;
    this.state.connectionLabel = label || (value ? 'Connected · ' + (this.state.protocol === 'http' ? 'HTTP' : 'Live') : 'Reconnecting…');
    this.emit('connection');
  }
  nextRetryDelay() {
    // 1s, 2s, 4s, then at most 10s; jitter avoids all phones retrying together.
    return Math.min(10000, 1000 * 2 ** Math.min(this.retryAttempt++, 4) + this.random() * 250);
  }
  async request(path, options = {}) {
    const controller = new AbortController();
    this.requests.add(controller);
    const timeout = this.timers.setTimeout(() => controller.abort(), 25000);
    try {
      const response = await this.fetch(this.origin + '/api' + path, {
        credentials:'same-origin', ...options, signal:controller.signal,
        headers:{'Content-Type':'application/json', ...options.headers}
      });
      const text = response.status === 204 ? '' : await response.text();
      let data;
      try { data = text ? JSON.parse(text) : null; } catch { data = null; }
      if (!response.ok) {
        const error = new Error(data?.error || 'The server could not complete this request.');
        error.status = response.status; throw error;
      }
      return data;
    } finally {
      this.timers.clearTimeout(timeout); this.requests.delete(controller);
    }
  }
  post(path, data) { return this.request(path, {method:'POST', body:JSON.stringify(data)}); }
  async register(details) { this.start(await this.post('/register', details)); }
  async login(details) { this.start(await this.post('/login', details)); }
  async restore() { this.start(await this.request('/me')); }
  async logout() { await this.post('/logout', {}); this.endSession(false); }
  listUsers() { return this.request('/users'); }
  getMetrics() { return this.request('/metrics'); }
  async createConversation(details) {
    const generation = this.generation;
    const chat = await this.post('/conversations', details);
    if (generation !== this.generation) throw new Error('Connection changed. Please try again.');
    this.state.conversations.set(chat.id, chat); this.emit(); return chat;
  }
  setActive(id) { this.state.active = id; this.state.unread.delete(id); this.emit('selection'); }
  setProtocol(protocol) {
    if (!['http', 'websocket'].includes(protocol)) throw new Error('Unknown protocol.');
    this.state.protocol = protocol;
    try { this.storage.setItem('link.protocol', protocol); } catch { }
    this.connect();
  }
  outboxKey() { return 'link.outbox.' + this.state.user.id; }
  persist(pending = this.state.pending) { this.storage.setItem(this.outboxKey(), JSON.stringify(pending)); }
  start(user) {
    this.stop();
    Object.assign(this.state, {user, active:null, cursor:0, syncing:true, connected:false,
      conversations:new Map(), messages:new Map(), receipts:new Map(), unread:new Map(), pending:[]});
    this.receiptsToSend.clear();
    try {
      const stored = JSON.parse(this.storage.getItem(this.outboxKey()) || '[]');
      if (Array.isArray(stored)) this.state.pending = stored.filter(m =>
        typeof m.clientMessageId === 'string' && Number.isSafeInteger(m.conversationId) && typeof m.body === 'string');
    } catch { this.emit('error', 'Could not read the saved outbox on this device.'); }
    this.emit('login'); this.connect();
  }
  stop() {
    this.generation++;
    for (const controller of this.requests) controller.abort();
    this.requests.clear();
    this.timers.clearTimeout(this.reconnectTimer);
    this.timers.clearInterval(this.heartbeat);
    this.timers.clearInterval(this.retryTimer);
    this.timers.clearInterval(this.presenceTimer);
    if (this.socket) { this.socket.onclose = null; this.socket.close(); this.socket = null; }
    this.sending.clear();
  }
  endSession(expired = true) {
    this.stop();
    this.state.user = null; this.state.connected = false;
    this.state.conversations.clear(); this.state.messages.clear(); this.state.receipts.clear();
    this.state.pending = []; this.state.unread.clear(); this.state.active = null;
    this.receiptsToSend.clear(); this.emit(expired ? 'expired' : 'logout');
  }
  connect() {
    this.stop();
    if (!this.state.user) return;
    this.retryAttempt = 0;
    const generation = this.generation;
    this.connected(false, 'Connecting…');
    this.retryTimer = this.timers.setInterval(() => { this.flushOutbox(); this.flushReceipts(); }, 5000);
    if (this.state.protocol === 'http') {
      this.refreshPresence(generation);
      this.presenceTimer = this.timers.setInterval(() => this.refreshPresence(generation), 2000);
      this.poll(generation);
    }
    else this.openSocket(generation);
  }
  offline() { this.connected(false, 'Offline · messages stay queued'); }
  reconnectIfNeeded() { if (this.state.user && !this.state.connected) this.connect(); }
  current(generation) { return generation === this.generation && this.state.user !== null; }

  async refreshPresence(generation) {
    if (!this.current(generation) || this.presenceRunning === generation) return;
    this.presenceRunning = generation;
    try { await this.post('/presence', {clientId:this.deviceId}); }
    catch { /* The event loop owns reconnect and session handling. */ }
    finally { if (this.presenceRunning === generation) this.presenceRunning = null; }
  }

  openSocket(generation) {
    if (!this.current(generation)) return;
    const socket = new this.Socket(this.origin.replace(/^http/, 'ws') + '/ws/chat');
    this.socket = socket;
    const current = () => this.current(generation) && this.socket === socket;
    socket.onopen = () => {
      if (!current()) { socket.close(); return; }
      this.lastPong = Date.now(); this.connected(true);
      socket.send(JSON.stringify({type:'SYNC', after:this.state.cursor}));
      this.flushOutbox(); this.flushReceipts();
      this.timers.clearInterval(this.heartbeat);
      this.heartbeat = this.timers.setInterval(() => {
        if (!current()) return;
        if (Date.now() - this.lastPong > 35000) { socket.close(); return; }
        if (socket.readyState === 1) socket.send(JSON.stringify({type:'PING'}));
      }, 10000);
    };
    socket.onmessage = event => {
      if (!current()) return;
      try {
        const data = JSON.parse(event.data);
        if (data.type === 'EVENTS') this.processEvents(data.events);
        if (data.type === 'ACK') this.accepted(data.message);
        if (data.type === 'SYNCED') { this.state.syncing = false; this.retryAttempt = 0; this.emit(); }
        if (data.type === 'PONG') { this.lastPong = Date.now(); this.retryAttempt = 0; }
        if (data.type === 'ERROR') {
          if (data.status === 401) { this.endSession(); return; }
          this.rejectPending(data.clientMessageId, data.error);
          this.emit('error', data.error);
        }
      } catch {
        this.emit('error', 'Could not process a server event. Reconnecting to recover it.'); socket.close();
      }
    };
    socket.onclose = async () => {
      if (!current()) return;
      this.timers.clearInterval(this.heartbeat); this.connected(false);
      try { await this.request('/me'); }
      catch (error) {
        if (!current()) return;
        if (error.status === 401) { this.endSession(); return; }
      }
      if (!current()) return;
      this.reconnectTimer = this.timers.setTimeout(() => this.openSocket(generation), this.nextRetryDelay());
    };
    socket.onerror = () => socket.close();
  }
  async poll(generation) {
    while (this.current(generation)) {
      try {
        const wait = this.state.connected ? 20 : 0;
        const data = await this.request('/events?after=' + this.state.cursor + '&waitSeconds=' + wait);
        if (!this.current(generation)) return;
        this.retryAttempt = 0; this.connected(true); this.processEvents(data.events);
        if (data.events.length < 250) { this.state.syncing = false; this.emit(); }
        this.flushOutbox(); this.flushReceipts();
      } catch (error) {
        if (!this.current(generation)) return;
        if (error.status === 401) { this.endSession(); return; }
        this.connected(false);
        await new Promise(resolve => this.timers.setTimeout(resolve, this.nextRetryDelay()));
      }
    }
  }
  processEvents(events) {
    for (const event of events) {
      if (event.sequence <= this.state.cursor) continue;
      const data = event.data;
      if (data.type === 'CONVERSATION') this.state.conversations.set(data.conversation.id, data.conversation);
      else if (data.type === 'MESSAGE') {
        const message = data.message;
        const isNew = !this.state.messages.has(message.id);
        this.state.messages.set(message.id, message);
        if (message.senderId === this.state.user.id) this.removePending(message.clientMessageId);
        else {
          this.receiptsToSend.add(message.id);
          if (isNew && !this.state.syncing && message.conversationId !== this.state.active) {
            this.state.unread.set(message.conversationId, (this.state.unread.get(message.conversationId) || 0) + 1);
          }
        }
      } else if (data.type === 'DELIVERED') {
        if (!this.state.receipts.has(data.messageId)) this.state.receipts.set(data.messageId, new Set());
        this.state.receipts.get(data.messageId).add(data.userId);
      } else throw new Error('Unknown event type.');
      this.state.cursor = event.sequence; // Only after successful processing.
    }
    this.emit(); this.flushReceipts();
  }
  sendMessage(conversationId, text) {
    const body = text;
    if (!this.state.user || !this.state.conversations.has(conversationId)) throw new Error('Select a conversation first.');
    if (!body.trim() || body.length > 4000) throw new Error('Messages must contain 1–4000 characters.');
    const message = {clientMessageId:this.newId(), conversationId, body, sentAt:new Date().toISOString()};
    const pending = [...this.state.pending, message];
    try { this.persist(pending); }
    catch { throw new Error('Device storage is full or unavailable. Your message has not been sent.'); }
    this.state.pending = pending; this.emit(); this.flushOutbox();
  }
  removePending(id) {
    if (!this.state.pending.some(m => m.clientMessageId === id)) return;
    this.state.pending = this.state.pending.filter(m => m.clientMessageId !== id);
    try { this.persist(); } catch { /* Retrying a stale disk copy is safe. */ }
  }
  dismissPending(id) { this.removePending(id); this.emit(); }
  rejectPending(id, error) {
    const pending = this.state.pending.find(m => m.clientMessageId === id);
    if (pending) { pending.error = error; try { this.persist(); } catch { } this.emit(); }
  }
  accepted(message) {
    this.state.messages.set(message.id, message); this.removePending(message.clientMessageId); this.emit();
  }
  async flushOutbox() {
    if (!this.state.connected || !this.state.user) return;
    const generation = this.generation;
    for (const message of [...this.state.pending]) {
      if (!this.current(generation)) return;
      if (message.error || this.sending.has(message.clientMessageId)) continue;
      this.sending.set(message.clientMessageId, generation);
      try {
        if (this.state.protocol === 'websocket') {
          if (this.socket?.readyState === 1) this.socket.send(JSON.stringify({type:'SEND', ...message}));
        } else {
          const saved = await this.post('/messages', message);
          if (this.current(generation)) this.accepted(saved);
        }
      } catch (error) {
        if (!this.current(generation)) return;
        if (error.status === 401) { this.endSession(); return; }
        if (error.status >= 400 && error.status < 500) this.rejectPending(message.clientMessageId, error.message);
        else this.connected(false);
      } finally {
        if (this.sending.get(message.clientMessageId) === generation) this.sending.delete(message.clientMessageId);
      }
    }
  }
  async flushReceipts() {
    const generation = this.generation;
    if (!this.state.connected || !this.state.user || this.receiptsRunning === generation) return;
    this.receiptsRunning = generation;
    try {
      for (const id of [...this.receiptsToSend]) {
        if (!this.current(generation)) return;
        await this.post('/receipts', {messageId:id});
        if (!this.current(generation)) return;
        this.receiptsToSend.delete(id);
      }
    } catch { /* Idempotent receipts retry on the next timer. */ }
    finally { if (this.receiptsRunning === generation) this.receiptsRunning = null; }
  }
}
