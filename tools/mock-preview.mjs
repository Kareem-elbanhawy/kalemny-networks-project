import http from 'node:http';
import {readFile} from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const staticRoot = path.join(root, 'src/main/resources/static');
const types = {'.html':'text/html','.js':'text/javascript','.mjs':'text/javascript','.css':'text/css','.svg':'image/svg+xml'};
http.createServer(async (request, response) => {
  try {
    const route = new URL(request.url, 'http://localhost').pathname;
    if (route === '/__mock-entry.mjs') {
      response.setHeader('Content-Type', 'text/javascript');
      response.end("import {mountChat} from '/app.js'; import {MockChatClient} from '/__mock-client.mjs'; document.title='Kalemny · MOCK PREVIEW'; mountChat(new MockChatClient());");
      return;
    }
    if (route === '/__mock-client.mjs') {
      response.setHeader('Content-Type', 'text/javascript');
      response.end(await readFile(path.join(root,'tools/mock-chat-client.mjs'))); return;
    }
    const file = path.resolve(staticRoot, '.' + (route === '/' ? '/index.html' : decodeURIComponent(route)));
    if (!file.startsWith(staticRoot + path.sep)) { response.writeHead(403); response.end(); return; }
    let content = await readFile(file);
    if (file.endsWith('index.html')) content = content.toString().replace('/main.js','/__mock-entry.mjs');
    response.setHeader('Content-Type', types[path.extname(file)] || 'application/octet-stream');
    response.end(content);
  } catch { response.writeHead(404); response.end('Not found'); }
}).listen(8083, '127.0.0.1', () => console.log('MOCK UI ONLY: http://localhost:8083 · no Java server, accounts or persistent messages'));
