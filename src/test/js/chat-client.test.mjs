import test from 'node:test';
import assert from 'node:assert/strict';
import {ChatClient} from '../../main/resources/static/js/client/chat-client.mjs';
import {MockChatClient} from '../../../tools/mock-chat-client.mjs';

class MemoryStorage {
  data = new Map();
  getItem(key) { return this.data.get(key) ?? null; }
  setItem(key, value) { this.data.set(key, value); }
}
class FakeSocket {
  static all = [];
  readyState = 0;
  sent = [];
  constructor(url) { this.url = url; FakeSocket.all.push(this); }
  send(text) { this.sent.push(JSON.parse(text)); }
  close() { this.readyState = 3; }
  open() { this.readyState = 1; this.onopen(); }
  receive(data) { this.onmessage({data:JSON.stringify(data)}); }
}
function harness(extra = {}) {
  const scheduled = new Map(); let timerId = 0;
  const timers = {
    setTimeout(fn, delay) { scheduled.set(++timerId, {fn,delay}); return timerId; },
    clearTimeout(id) { scheduled.delete(id); },
    setInterval() { return ++timerId; }, clearInterval() {}
  };
  const storage = extra.storage || new MemoryStorage();
  const client = new ChatClient({origin:'http://test.local', Socket:FakeSocket, storage, timers,
    newId:() => 'stable-client-message-id', random:() => 0,
    fetch:async () => ({ok:true,status:200,text:async () => '{}'}), ...extra});
  return {client,storage,scheduled};
}
const user = {id:1, username:'alice', displayName:'Alice'};
const chat = {id:10,title:'',group:false,members:[user,{id:2,displayName:'Bob'}]};
test('message content preserves whitespace, Arabic, escapes and separate lines', () => {
  const {client} = setup();
  const body = '  مرحبا "quotes" {braces} | \\ literal \\n \\t\nsecond line\t  ';
  client.sendMessage(10, body);
  assert.equal(client.getSnapshot().pending[0].body, body);
  assert.throws(() => client.sendMessage(10, ' \n\t '), /1–4000/);
  client.stop();
});
function message(id = 20, senderId = 2) {
  return {id,senderId,conversationId:10,clientMessageId:'stable-client-message-id',body:'hello',sentAt:'2026-12-05T10:00:00Z'};
}
function setup(extra) {
  const h = harness(extra); h.client.start(user);
  h.client.processEvents([{sequence:1,data:{type:'CONVERSATION',conversation:chat}}]);
  return h;
}

test('offline sends persist before acknowledgment and survive a new client instance', () => {
  const {client,storage} = setup();
  client.sendMessage(10, 'hello');
  assert.equal(client.getSnapshot().pending.length, 1);
  assert.equal(JSON.parse(storage.getItem('link.outbox.1'))[0].clientMessageId, 'stable-client-message-id');
  const restored = harness({storage}).client; restored.start(user);
  assert.equal(restored.getSnapshot().pending[0].body, 'hello');
  client.stop(); restored.stop();
});

test('full storage does not silently accept or send an unpersisted message', () => {
  const {client,storage} = setup();
  storage.setItem = () => { throw new Error('Quota exceeded'); };
  assert.throws(() => client.sendMessage(10, 'hello'), /not been sent/);
  assert.equal(client.getSnapshot().pending.length, 0);
  client.stop();
});

test('missing ACK retries keep the same identity and ACK clears the outbox', async () => {
  const {client,storage} = setup(); const socket = client.socket;
  client.sendMessage(10, 'hello'); socket.open(); await client.flushOutbox();
  const sent = socket.sent.filter(f => f.type === 'SEND');
  assert.equal(sent.length, 2);
  assert.equal(sent[0].clientMessageId, sent[1].clientMessageId);
  socket.receive({type:'ACK', message:message(20,1)});
  assert.equal(client.getSnapshot().pending.length, 0);
  assert.deepEqual(JSON.parse(storage.getItem('link.outbox.1')), []);
  assert.equal(client.getSnapshot().messages.size, 1);
  client.stop();
});

test('replayed events deduplicate messages and recipient receipts', () => {
  const {client} = setup();
  const events = [{sequence:2,data:{type:'MESSAGE',message:message()}},
    {sequence:3,data:{type:'DELIVERED',messageId:20,userId:2}}];
  client.processEvents(events); client.processEvents(events);
  assert.equal(client.getSnapshot().messages.size, 1);
  assert.equal(client.getSnapshot().receipts.get(20).size, 1);
  assert.equal(client.getSnapshot().cursor, 3); client.stop();
});

test('history stays in synchronization mode until explicit SYNCED frame', () => {
  const {client} = setup(); client.socket.open();
  client.socket.receive({type:'EVENTS',events:[{sequence:2,data:{type:'MESSAGE',message:message()}}]});
  assert.equal(client.getSnapshot().syncing, true);
  assert.equal(client.getSnapshot().unread.size, 0);
  client.socket.receive({type:'SYNCED',after:2});
  client.socket.receive({type:'EVENTS',events:[{sequence:3,data:{type:'MESSAGE',message:message(21)}}]});
  assert.equal(client.getSnapshot().unread.get(10), 1);
  client.setActive(10); assert.equal(client.getSnapshot().unread.size, 0); client.stop();
});

test('unknown event does not advance recovery cursor', () => {
  const {client} = setup();
  assert.throws(() => client.processEvents([{sequence:9,data:{type:'UNKNOWN'}}]));
  assert.equal(client.getSnapshot().cursor, 1); client.stop();
});

test('reconnect backoff increases and is bounded', () => {
  const {client} = harness();
  assert.deepEqual(Array.from({length:7}, () => client.nextRetryDelay()), [1000,2000,4000,8000,10000,10000,10000]);
});

test('a late old HTTP ACK cannot insert a prior user message into a new account', async () => {
  let resolveSend;
  const {client} = setup({fetch:async url => {
    if (url.endsWith('/messages')) return new Promise(resolve => { resolveSend = resolve; });
    return {ok:true,status:200,text:async () => '{}'};
  }});
  client.sendMessage(10, 'hello');
  client.state.protocol = 'http'; client.state.connected = true;
  const flushing = client.flushOutbox();
  client.state.protocol = 'websocket'; client.start({id:3,username:'charlie',displayName:'Charlie'});
  resolveSend({ok:true,status:200,text:async () => JSON.stringify(message(20,1))}); await flushing;
  assert.equal(client.getSnapshot().user.id, 3);
  assert.equal(client.getSnapshot().messages.size, 0); client.stop();
});

test('a late old HTTP error cannot log out a new user', async () => {
  let resolveSend;
  const {client} = setup({fetch:async () => new Promise(resolve => { resolveSend = resolve; })});
  client.sendMessage(10, 'hello'); client.state.protocol = 'http'; client.state.connected = true;
  const flushing = client.flushOutbox();
  client.state.protocol = 'websocket'; client.start({id:3,displayName:'Charlie'});
  resolveSend({ok:false,status:401,text:async () => '{"error":"expired"}'}); await flushing;
  assert.equal(client.getSnapshot().user.id, 3); client.stop();
});

test('old socket frames are ignored after a protocol/session generation changes', () => {
  const {client} = setup(); const old = client.socket;
  client.connect(); old.receive({type:'ACK', message:message(20,1)});
  assert.equal(client.getSnapshot().messages.size, 0); client.stop();
});

test('logout clears visible state but retains unsent messages for the same user', async () => {
  const {client,storage} = setup(); client.sendMessage(10, 'hello');
  await client.logout();
  assert.equal(client.getSnapshot().user, null);
  assert.equal(client.getSnapshot().conversations.size, 0);
  assert.equal(JSON.parse(storage.getItem('link.outbox.1')).length, 1);
});

test('permanent rejection remains visible and is not resent indefinitely', async () => {
  const {client} = setup(); client.sendMessage(10, 'hello'); client.socket.open();
  client.socket.receive({type:'ERROR',status:403,clientMessageId:'stable-client-message-id',error:'Not a member'});
  const before = client.socket.sent.length; await client.flushOutbox();
  assert.equal(client.socket.sent.length, before);
  assert.equal(client.getSnapshot().pending[0].error, 'Not a member');
  client.dismissPending('stable-client-message-id'); assert.equal(client.getSnapshot().pending.length, 0);
  client.stop();
});

test('offline UI fixture supplies the same account, chat, send and metrics contract', async () => {
  const mock = new MockChatClient(); const reasons = [];
  mock.subscribe((state, reason) => reasons.push(reason));
  await mock.restore();
  const people = await mock.listUsers();
  const chat = await mock.createConversation({group:false,memberIds:[people[1].id]});
  mock.setActive(chat.id); mock.sendMessage(chat.id, 'UI fixture test');
  assert.equal(mock.getSnapshot().user.id, 1);
  assert.equal(mock.getSnapshot().active, chat.id);
  assert.equal([...mock.getSnapshot().messages.values()].at(-1).body, 'UI fixture test');
  assert.equal((await mock.getMetrics()).mock, true);
  assert.ok(reasons.includes('login')); await mock.logout();
  assert.equal(mock.getSnapshot().user, null);
});
