/** Development fixture only. Never included in the production Java application. */
export class MockChatClient {
  constructor() {
    this.people = [
      {id:1,username:'preview',displayName:'Preview User'},
      {id:2,username:'omar',displayName:'Omar'},
      {id:3,username:'mariam',displayName:'Mariam'}
    ];
    this.listeners = new Set(); this.id = 10;
    this.state = {user:null, conversations:new Map(), messages:new Map(), receipts:new Map(),
      unread:new Map(), pending:[], active:null, connected:true, protocol:'websocket',
      connectionLabel:'Mock preview · no server'};
  }
  getSnapshot() { return {...this.state}; }
  subscribe(fn) { this.listeners.add(fn); return () => this.listeners.delete(fn); }
  emit(reason = 'change') { for (const fn of this.listeners) fn(this.getSnapshot(), reason); }
  async restore() { return this.login(); }
  async register() { return this.login(); }
  async login() {
    this.state.user = this.people[0];
    this.state.conversations.set(1, {id:1,title:'The study circle',group:true,members:this.people});
    this.state.messages.set(1, {id:1,conversationId:1,senderId:2,body:'A place for your next good conversation.',sentAt:new Date().toISOString()});
    this.emit('login');
  }
  async logout() { this.state.user = null; this.emit('logout'); }
  async listUsers() { return this.people; }
  async createConversation(details) {
    const chat = {id:++this.id,title:details.title,group:details.group,
      members:this.people.filter(u => u.id === 1 || details.memberIds.includes(u.id))};
    this.state.conversations.set(chat.id,chat); this.emit(); return chat;
  }
  setActive(id) { this.state.active = id; this.state.unread.delete(id); this.emit('selection'); }
  setProtocol(mode) { this.state.protocol = mode; this.emit(); }
  sendMessage(conversationId, body) {
    const id = ++this.id;
    this.state.messages.set(id,{id,conversationId,body,senderId:1,sentAt:new Date().toISOString()});
    this.state.receipts.set(id,new Set([2])); this.emit();
  }
  dismissPending() {}
  offline() { this.state.connected = false; this.emit(); }
  reconnectIfNeeded() { this.state.connected = true; this.emit(); }
  async getMetrics() {
    return {activeConnections:0,webSocketConnections:0,httpActiveConnections:0,messagesPerSecond:0,payloadBytesPerSecond:0,
      storedMessages:this.state.messages.size,duplicateRetries:0,mock:true};
  }
}
