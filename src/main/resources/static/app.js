export function mountChat(client) {
// Rendering and interactions only. ChatClient owns transport and delivery state.
const $ = id => document.getElementById(id);
let state = client.getSnapshot();
const ui = {people:[], selectedPeople:new Set(), filter:'all', group:false,
  registering:true, lastMetrics:null};

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.classList.add('icon');
  const use = document.createElementNS(svg.namespaceURI, 'use');
  use.setAttribute('href', '#i-' + name); svg.append(use); return svg;
}
function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text; // Never render messages as HTML.
  return node;
}
function initials(name) { return name.trim().split(/\s+/).slice(0, 2).map(p => p[0]).join('').toUpperCase(); }
function avatar(name, id, group = false) {
  const node = element('span', 'avatar tone-' + (id % 5));
  if (group) { node.classList.add('group-avatar'); node.append(icon('users')); }
  else node.textContent = initials(name);
  return node;
}
function title(chat) {
  return chat.group ? chat.title : (chat.members.find(m => m.id !== state.user.id)?.displayName || 'Private chat');
}
function time(value) { return new Date(value).toLocaleTimeString([], {hour:'2-digit', minute:'2-digit'}); }
function toast(message) {
  $('toast').textContent = message; $('toast').classList.remove('hidden');
  clearTimeout(toast.timer); toast.timer = setTimeout(() => $('toast').classList.add('hidden'), 4500);
}
function setAuthMode(registering) {
  ui.registering = registering;
  $('register-tab').classList.toggle('selected', registering);
  $('login-tab').classList.toggle('selected', !registering);
  $('display-name-label').classList.toggle('hidden', !registering);
  $('display-name').required = registering;
  $('auth-title').textContent = registering ? 'Make yourself at home.' : 'Good to have you back.';
  $('auth-subtitle').textContent = registering ? 'Create your account and find your people.' : 'Your conversations are right where you left them.';
  $('auth-submit').textContent = registering ? 'Create account' : 'Sign in';
  $('password').autocomplete = registering ? 'new-password' : 'current-password';
  $('auth-error').textContent = '';
}
$('register-tab').onclick = () => setAuthMode(true);
$('login-tab').onclick = () => setAuthMode(false);
$('show-password').onclick = () => {
  const showing = $('password').type === 'password';
  $('password').type = showing ? 'text' : 'password'; $('show-password').textContent = showing ? 'Hide' : 'Show';
};
$('auth-form').onsubmit = async (event) => {
  event.preventDefault(); $('auth-submit').disabled = true; $('auth-error').textContent = '';
  try {
    await client[ui.registering ? 'register' : 'login']({
      username:$('username').value, displayName:$('display-name').value, password:$('password').value
    });
    $('password').value = '';
  } catch (error) { $('auth-error').textContent = error.message; }
  finally { $('auth-submit').disabled = false; }
};


client.subscribe((snapshot, reason, message) => {
  state = snapshot;
  if (reason === 'error') toast(message);
  if (reason === 'login') {
    $('auth-screen').classList.add('hidden'); $('chat-screen').classList.remove('hidden');
    $('chat-screen').classList.remove('chat-open');
    $('message-input').value = ''; $('chat-search').value = '';
    $('my-avatar').textContent = initials(state.user.displayName);
    $('my-avatar').title = state.user.displayName;
    $('my-name').textContent = state.user.displayName;
  }
  if (reason === 'expired' || reason === 'logout') {
    document.querySelectorAll('dialog[open]').forEach(d => d.close());
    $('chat-screen').classList.add('hidden'); $('auth-screen').classList.remove('hidden');
    setAuthMode(false);
    $('auth-error').textContent = reason === 'expired' ? 'Your session ended. Sign in to reconnect.' : '';
  }
  if (!state.user) return;
  $('protocol-select').value = state.protocol;
  $('connection-label').textContent = state.connectionLabel;
  $('connection-dot').className = 'connection-dot ' + (state.connected ? 'online' : 'offline');
  $('transport-caption').textContent = state.connected ? (state.protocol === 'http' ? 'HTTP long polling' : 'WebSocket') : 'Offline · messages stay queued';
  renderConversations(); renderChat(reason !== 'selection' && reason !== 'login');
});
$('logout-button').onclick = async () => {
  try { await client.logout(); }
  catch { toast('Reconnect before signing out. Your queued messages are kept on this device.'); }
};
window.addEventListener('online', () => client.reconnectIfNeeded());
window.addEventListener('offline', () => client.offline());
document.addEventListener('visibilitychange', () => {
  if (!document.hidden) client.reconnectIfNeeded();
});

function lastMessage(chatId) {
  const list = [...state.messages.values()].filter(m => m.conversationId === chatId);
  return list.sort((a,b) => b.id - a.id)[0];
}
function renderConversations() {
  const container = $('conversation-list'); container.replaceChildren();
  $('conversation-count').textContent = state.conversations.size;
  const search = $('chat-search').value.toLowerCase();
  const conversations = [...state.conversations.values()].filter(chat =>
    title(chat).toLowerCase().includes(search) && (ui.filter !== 'group' || chat.group) &&
    (ui.filter !== 'unread' || state.unread.get(chat.id))
  ).sort((a,b) => (lastMessage(b.id)?.id || 0) - (lastMessage(a.id)?.id || 0) || b.id - a.id);
  if (!conversations.length) {
    const empty = element('div', 'list-empty');
    empty.append(element('strong', '', state.conversations.size ? 'Nothing here just yet.' : 'Your inbox, a fresh start.'));
    empty.append(element('span', '', state.conversations.size ? 'Try a different search or filter.' : 'Tap + to find a teammate and say hello.'));
    container.append(empty);
  }
  for (const chat of conversations) {
    const last = lastMessage(chat.id);
    const row = element('button', 'chat-row' + (state.active === chat.id ? ' selected' : ''));
    row.setAttribute('aria-label', 'Open ' + title(chat));
    row.append(avatar(title(chat), chat.id, chat.group));
    const copy = element('div', 'chat-row-copy'); const top = element('div', 'chat-row-top');
    top.append(element('strong', '', title(chat)), element('time', '', last ? time(last.sentAt) : 'New'));
    const bottom = element('div', 'chat-row-bottom');
    bottom.append(element('p', '', last ? (last.senderId === state.user.id ? 'You: ' : '') + last.body : 'Start with a hello'));
    if (state.unread.get(chat.id)) bottom.append(element('span', 'unread-badge', state.unread.get(chat.id)));
    copy.append(top, bottom); row.append(copy); row.onclick = () => selectChat(chat.id); container.append(row);
  }
}
function selectChat(id) {
  $('chat-screen').classList.add('chat-open');
  client.setActive(id);
  if (window.innerWidth > 720) $('message-input').focus();
}
function renderChat(preserveScroll = false) {
  const chat = state.conversations.get(state.active);
  $('empty-chat').classList.toggle('hidden', !!chat); $('active-chat').classList.toggle('hidden', !chat);
  if (!chat) return;
  const newAvatar = avatar(title(chat), chat.id, chat.group); newAvatar.id = 'chat-avatar'; $('chat-avatar').replaceWith(newAvatar);
  $('chat-title').textContent = title(chat);
  $('chat-members').textContent = chat.group ? chat.members.map(m => m.id === state.user.id ? 'You' : m.displayName).join(', ') : '@' + chat.members.find(m => m.id !== state.user.id)?.username + ' · Private conversation';
  const container = $('message-list');
  const nearBottom = container.scrollHeight - container.scrollTop - container.clientHeight < 100;
  const previousScroll = container.scrollTop;
  container.replaceChildren();
  const saved = [...state.messages.values()].filter(m => m.conversationId === chat.id).sort((a,b) => a.id - b.id);
  const pending = state.pending.filter(m => m.conversationId === chat.id).map(m => ({...m, senderId:state.user.id, pending:true}));
  if (!saved.length && !pending.length) {
    const empty = element('div', 'chat-start'); empty.append(avatar(title(chat), chat.id, chat.group), element('strong', '', 'This is your space.'), element('p', '', 'Say hello to ' + title(chat) + '.')); container.append(empty);
  }
  let day = '';
  for (const message of [...saved, ...pending]) {
    const date = new Date(message.sentAt).toLocaleDateString([], {month:'long', day:'numeric', year:'numeric'});
    if (date !== day) { container.append(element('div', 'date-divider', date)); day = date; }
    const own = message.senderId === state.user.id;
    const sender = chat.members.find(m => m.id === message.senderId);
    const row = element('div', 'message-row' + (own ? ' own' : ''));
    if (!own) row.append(avatar(sender?.displayName || '?', message.senderId));
    const content = element('div', 'message-content');
    if (!own && chat.group) content.append(element('div', 'message-sender', sender?.displayName || 'Member'));
    content.append(element('div', 'bubble', message.body));
    const meta = element('div', 'message-meta'); meta.append(element('time', '', time(message.sentAt)));
    if (own) {
      const delivered = state.receipts.get(message.id)?.size || 0;
      const label = message.error ? 'Not sent' : message.pending ? 'Queued' : delivered ? 'Delivered' + (chat.group ? ' · ' + delivered : '') : 'Saved';
      const status = element('span', '', label); status.title = message.error || (delivered ? 'Received by ' + delivered + ' other member(s), not a read receipt.' : 'Saved means durably accepted by the server.'); meta.append(status);
      if (message.error) {
        const remove = element('button', 'retry-button', 'Dismiss');
        remove.onclick = () => { client.dismissPending(message.clientMessageId); }; meta.append(remove);
      }
    }
    content.append(meta); row.append(content); container.append(row);
  }
  container.scrollTop = !preserveScroll || nearBottom ? container.scrollHeight : previousScroll;
}
$('chat-search').oninput = renderConversations;
document.querySelectorAll('[data-filter]').forEach(button => button.onclick = () => {
  ui.filter = button.dataset.filter;
  document.querySelectorAll('[data-filter]').forEach(b => b.classList.toggle('selected', b === button)); renderConversations();
});
$('back-button').onclick = () => $('chat-screen').classList.remove('chat-open');
$('inbox-button').onclick = () => $('chat-screen').classList.remove('chat-open');
$('message-form').onsubmit = event => {
  event.preventDefault();
  const body = $('message-input').value; if (!body.trim() || !state.active) return;
  try {
    client.sendMessage(state.active, body);
    $('message-input').value = ''; $('message-input').style.height = '';
    renderChat();
  } catch (error) { toast(error.message); }
};
$('message-input').onkeydown = event => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) { event.preventDefault(); $('message-form').requestSubmit(); }
};
$('message-input').oninput = () => { $('message-input').style.height = 'auto'; $('message-input').style.height = Math.min($('message-input').scrollHeight, 130) + 'px'; };

async function newChat() {
  ui.selectedPeople.clear(); $('people-search').value = ''; $('group-name').value = '';
  $('new-chat-error').textContent = ''; setGroup(false); $('new-chat-dialog').showModal();
  $('people-list').replaceChildren(element('p', 'list-empty', 'Finding your people…'));
  try { ui.people = (await client.listUsers()).filter(u => u.id !== state.user.id); renderPeople(); }
  catch (error) { $('new-chat-error').textContent = error.message; }
}
function setGroup(group) {
  ui.group = group; ui.selectedPeople.clear();
  $('private-tab').classList.toggle('selected', !group); $('group-tab').classList.toggle('selected', group);
  $('group-name-label').classList.toggle('hidden', !group); $('group-name').required = group;
  renderPeople();
}
function renderPeople() {
  const container = $('people-list'); container.replaceChildren();
  const search = $('people-search').value.toLowerCase();
  const people = ui.people.filter(u => (u.username + ' ' + u.displayName).toLowerCase().includes(search));
  for (const user of people) {
    const row = element('label', 'person-row'); row.append(avatar(user.displayName, user.id));
    const copy = element('div'); copy.append(element('strong', '', user.displayName), element('small', '', '@' + user.username)); row.append(copy);
    const input = element('input'); input.type = ui.group ? 'checkbox' : 'radio'; input.name = 'person'; input.checked = ui.selectedPeople.has(user.id);
    input.onchange = () => {
      if (!ui.group) ui.selectedPeople.clear();
      if (input.checked) ui.selectedPeople.add(user.id); else ui.selectedPeople.delete(user.id);
    };
    row.append(input); container.append(row);
  }
  if (!people.length) container.append(element('p', 'list-empty', ui.people.length ? 'No people match your search.' : 'Your teammates will appear here once they create an account on this server.'));
}
$('new-chat-button').onclick = newChat; $('empty-new-chat').onclick = newChat;
$('private-tab').onclick = () => setGroup(false); $('group-tab').onclick = () => setGroup(true);
$('people-search').oninput = renderPeople;
$('new-chat-form').onsubmit = async event => {
  event.preventDefault(); $('new-chat-error').textContent = '';
  if (!ui.selectedPeople.size) { $('new-chat-error').textContent = 'Choose at least one person.'; return; }
  $('create-chat-button').disabled = true;
  try {
    const chat = await client.createConversation( {memberIds:[...ui.selectedPeople], title:$('group-name').value, group:ui.group});
    $('new-chat-dialog').close(); selectChat(chat.id);
  } catch (error) { $('new-chat-error').textContent = error.message; }
  finally { $('create-chat-button').disabled = false; }
};
document.querySelectorAll('[data-close]').forEach(button => button.onclick = () => $(button.dataset.close).close());
document.querySelectorAll('dialog').forEach(dialog => dialog.addEventListener('click', event => {
  if (event.target === dialog) { const r = dialog.getBoundingClientRect(); if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) dialog.close(); }
}));

async function refreshMetrics() {
  if (!$('metrics-dialog').open || !state.user) return;
  try {
    const data = await client.getMetrics(); ui.lastMetrics = data;
    const labels = {activeConnections:'Active connections', webSocketConnections:'WebSocket connections', httpActiveConnections:'HTTP connections', messagesPerSecond:'Messages / second', payloadBytesPerSecond:'Payload bytes / second', storedMessages:'Saved messages'};
    $('metric-grid').replaceChildren();
    for (const [key,label] of Object.entries(labels)) {
      const card = element('div', 'metric-card'); card.append(element('strong', '', Number(data[key]).toLocaleString()), element('span', '', label)); $('metric-grid').append(card);
    }
  } catch { $('metric-grid').replaceChildren(element('p', 'muted', 'Server unavailable. Reconnecting…')); }
}
$('metrics-button').onclick = () => { $('metrics-dialog').showModal(); refreshMetrics(); };
$('protocol-select').onchange = () => {
  client.setProtocol($('protocol-select').value);
  toast('Switched to ' + (state.protocol === 'http' ? 'HTTP long polling' : 'WebSocket') + '.');
};
$('export-metrics').onclick = () => {
  if (!ui.lastMetrics) { toast('Wait for a metrics snapshot first.'); return; }
  const data = {...ui.lastMetrics, capturedAt:new Date().toISOString(), selectedProtocol:state.protocol};
  const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], {type:'application/json'}));
  const link = element('a'); link.href = url; link.download = 'kalemny-metrics.json'; link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000);
};
setInterval(refreshMetrics, 2000);
client.restore().catch(error => {
  if (error.status !== 401) $('auth-error').textContent = 'Cannot reach the server. Check that Kalemny is running.';
});

}
