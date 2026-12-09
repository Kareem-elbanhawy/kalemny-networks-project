"""Generate the three-page design report from recorded benchmark results.
Requires reportlab; run from the repository root: python tools/create_report.py
"""
import json
from pathlib import Path
from xml.sax.saxutils import escape
from reportlab.lib import colors
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.enums import TA_LEFT
from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer, Table, TableStyle, PageBreak
from reportlab.lib.pagesizes import A4

ROOT = Path(__file__).resolve().parent.parent
data = json.loads((ROOT / 'docs/benchmark-results.json').read_text(encoding='utf-8'))
ink = colors.HexColor('#232b27')
sage = colors.HexColor('#5d7162')
body = ParagraphStyle('Body', fontName='Helvetica', fontSize=11, leading=12, textColor=ink, spaceAfter=5)
bullet = ParagraphStyle('Bullet', parent=body, leftIndent=12, firstLineIndent=-10, spaceAfter=5)
heading = ParagraphStyle('Heading', parent=body, fontName='Helvetica-Bold', fontSize=12, leading=14, textColor=sage, spaceBefore=8, spaceAfter=6)
title = ParagraphStyle('Title', parent=body, fontName='Helvetica-Bold', fontSize=12, leading=14, spaceAfter=9)
small = ParagraphStyle('Small', parent=body, fontSize=11, leading=13)
story = []

# Team details shown on page 1. Edit here, then re-run this script.
TEAM = [
    ('Yassin El Agamy', '64-6842'),
    ('Kareem Elbanhawy', '64-6937'),
    ('Ahmed Ouda Sweillem', '64-7594'),
    ('Petro Gad', '64-5887'),
]
REPOSITORY = 'github.com/Kareem-elbanhawy/kalemny-networks-project'

def p(text, style=body): story.append(Paragraph(text, style))
def h(text): p(text, heading)
def b(text): p('- ' + text, bullet)
def page(title_text, subtitle):
    p(title_text, title); p(subtitle, small); story.append(Spacer(1, 7))

page('Kalemny / Design report', 'CSEN 503 - Real-Time Client-Server Messaging System')
b('<b>Team:</b> ' + ', '.join(f'{name} ({uid})' for name, uid in TEAM) + '. <b>Repository:</b> ' + REPOSITORY + '.')
h('Architecture and OOP')
b('One laptop runs Java 17 / Spring Boot. Four phones use a responsive browser interface. The laptop serves both the interface and messaging endpoints on port 8080.')
b('Composition separates domain objects, repository, services and protocol handlers. Constructor injection shares ChatService between HTTP and WebSocket. Simple model classes avoid unnecessary abstractions.')
b('ChatRepository owns SQL; ChatService owns message rules; AuthService owns sessions; MetricsService owns counters. Browser ChatClient owns networking and state; app.js renders the interface without direct network calls.')
h('IP stack decisions')
b('<b>Application:</b> HTTP long polling and a JSON command/event protocol over WebSocket. Both exchange actual chat messages. UTF-8 JSON carries IDs, bodies, timestamps and event sequences.')
b('<b>Transport:</b> both modes use TCP through the Java/Spring server. TCP orders bytes within a connection; application acknowledgments and persistent replay handle reconnection and ambiguous send outcomes.')
b('<b>Network:</b> clients address the laptop by its LAN IPv4 address. DHCP supplies addresses on a typical Wi-Fi network. Server binds to 0.0.0.0; clients never use their own localhost address.')
b('<b>Link/physical:</b> laptop and phones share Wi-Fi; avoid client isolation. Permit the server on the private-network firewall and keep the laptop awake. No router or TCP stack is implemented by the application.')
h('Additional functionality')
b('<b>Registration and persistence:</b> unique usernames, salted PBKDF2 password hashes, expiring HttpOnly session cookies, and a file-backed H2 database. Accounts and full history are available after login on another device.')
b('<b>Registration limits:</b> no password reset; sessions expire after 24 hours and server restart requires login. History persists in data/link.mv.db; no end-to-end encryption or protection from disk loss. Use the same server/database on every device.')
b('<b>Group chat:</b> 2-20 fixed members including creator (demonstrate at least 3). One message row plus one durable event per member enables offline replay. Each message carries its conversationId, keeping group and private logs separate.')
b('<b>Group limits:</b> no member editing, leaving, attachments or message deletion. Bodies are nonblank text, at most 4,000 UTF-16 code units. Larger groups increase fan-out work; page 3 compares 2 vs 4 users.')
b('Private conversations are unique per pair. Membership is checked before sending or acknowledging. Text is rendered with textContent, not inserted as HTML.')
story.append(PageBreak())

page('Protocols / Reliability', 'Implemented behavior and verification')
h('Shared format and field meanings')
b('UTF-8 JSON; type selects the command/event. Message fields: id = server message ID; conversationId = destination chat; senderId = authenticated author; clientMessageId = random retry key; body = exact text; sentAt = server UTC timestamp. IDs are integers except the client retry key.')
b('EVENTS contains events[], each with sequence (global event ID/cursor) and data. data.type is CONVERSATION (conversation: id, title, group flag, members[] public profiles), MESSAGE (message object), or DELIVERED (messageId and receiving userId). Profiles contain id, username and displayName; never password hashes.')
h('Protocol A: HTTP long polling')
b('POST /api/messages accepts {conversationId, clientMessageId, body}; HTTP 200 returns the saved message after commit. GET /api/events?after=N&amp;waitSeconds=20 returns EVENTS after the last processed sequence; waits up to 20 s when empty, batches at most 250, then the browser immediately polls again.')
b('POST /api/receipts with {messageId} returns {ok:true}; receipts are idempotent. Errors use HTTP 400/401/403/404/409 and {error: explanation}. Register/login use username/password (register adds displayName); success returns a public profile and a 24-hour HttpOnly session cookie.')
h('Protocol B: WebSocket commands/events')
b('/ws/chat upgrades HTTP to a persistent full-duplex socket. SEND adds type:"SEND" to the HTTP send fields; ACK contains message after commit. SYNC with after starts replay/live EVENTS. SYNCED with after confirms drained replay. RECEIVED with messageId records delivery. PING receives PONG.')
b('ERROR contains status and error, plus clientMessageId when known. The browser uses HTTP receipts for explicit success; WS RECEIVED is also implemented. JSON text frames are limited to 32 KiB. Socket control Ping/Pong every 2 s removes an unresponsive connection after 8 s; browser replies automatically.')
h('Differences, reliability and rules')
b('HTTP uses repeated client requests and per-request headers; WebSocket sends both ways on one upgraded connection without repeated HTTP envelopes. Both use TCP, identical storage/auth rules and replay. HTTP loads AND exchanges chat; JSON is the format, not a third protocol. Switch mode in Connection studio.')
b('Retry reuses (senderId, clientMessageId); SQL uniqueness prevents duplicate saves, a Map by server id prevents duplicate bubbles. A transaction commits the message and all member events before ACK; H2 WRITE_DELAY=0 makes accepted writes synchronous. Conflicting key reuse returns 409.')
b('Reconnect resumes after the last successfully applied sequence; full reload starts at zero. Event IDs may have gaps because delivery is per user. Retries back off from 1 to 10 s; network-online events reconnect immediately. Browser outbox persists per origin; only server-accepted messages have the disk guarantee.')
b('Membership checks prevent private leaks. Text preserves spaces, escapes and line breaks. Saved means server acceptance; Delivered means recipient software processed it, not human reading. Eight delivery workers isolate slow sockets. HTTP presence heartbeats every 2 s expire after 7 s; metrics refresh every 2 s.')
story.append(PageBreak())

page('Evaluation / Delivery', 'Measured loopback baseline - not a four-phone Wi-Fi result')
h('Measurement method')
b(escape(data['environment']) + '. Distance: not applicable (same laptop, loopback). Three trials/configuration: 5 warmups then 30 sequential messages; 128-byte ASCII bodies, 2 or 4 simulated clients.')
b('Latency is sender-to-recipient-to-sender acknowledgment RTT using one monotonic clock; group timing waits for all recipients. Both modes acknowledge through HTTP. No cross-device clock subtraction is used.')
b('Throughput counts delivered recipient copies per second in this sequential workload, not maximum capacity. Payload overhead counts received events, message ACKs and receipt responses in both modes; network headers and outgoing requests are excluded.')

table_rows = [[Paragraph(x, small) for x in ['Mode / users', 'Mean / p95<br/>RTT (ms)', 'Delivered<br/>copies/s', 'JSON bytes<br/>per copy']]]
for row in data['results']:
    table_rows.append([Paragraph(str(v), small) for v in [
        ('HTTP' if row['protocol']=='http' else 'WebSocket') + ' / ' + str(row['members']),
        f"{row['meanReceiptRttMs']:.2f} / {row['p95ReceiptRttMs']:.2f}",
        f"{row['deliveredCopiesPerSecond']:.2f}", f"{row['receivedEventBytesPerDeliveredCopy']:.2f}"]])
t = Table(table_rows, colWidths=[122,125,110,130], hAlign='LEFT')
t.setStyle(TableStyle([('BACKGROUND',(0,0),(-1,0),colors.HexColor('#eaf0eb')),('VALIGN',(0,0),(-1,-1),'TOP'),('LINEBELOW',(0,0),(-1,-1),.5,colors.HexColor('#dce2dd')),('TOPPADDING',(0,0),(-1,-1),9),('BOTTOMPADDING',(0,0),(-1,-1),9)]))
story.append(t); story.append(Spacer(1,9))
b('Trial-mean RTT standard deviation (ms), in table order: ' + ', '.join(f"{row.get('trialMeanStdDevMs',0):.2f}" for row in data['results']) + '. Means/p95 pool 90 measured messages per configuration.')
h('Interpretation and additional-feature comparison')
b('In this run WebSocket had lower mean/p95 receipt RTT. The scheduled 100 ms delivery check materially affects both modes; this is an implementation result, not a universal protocol claim.')
b('Comparing 2 users with 4 users evaluates group fan-out. Copy throughput increases because each group message produces three recipient copies. Lower RTT also raises sequential throughput. Shared group metadata reduces bytes/copy; WS wrappers add JSON bytes versus HTTP. Headers are excluded, so this is not total network efficiency.')
b('<b>Limitation:</b> these are file-backed loopback measurements on one laptop. They do not measure phone Wi-Fi performance or the effect of distance from the access point.')
h('Repository, verification and team')
b('Code, README and this report are in the GitHub repository. Each member committed their own modules; the shared interface was committed with all four members as co-authors.')
b('Developed with AI assistance. Each member reviewed and tested their module and can explain it and the full message path from sender to recipient.')
b('Reproduce correctness with run.ps1 -Test and measurements with run.ps1 -Benchmark. Raw results are in docs/benchmark-results.json and .csv; protocol details and demo steps are in docs/.')

def footer(canvas, doc):
    canvas.setStrokeColor(colors.HexColor('#dce2dd')); canvas.line(48,42,A4[0]-48,42)
    canvas.setFont('Helvetica',11); canvas.setFillColor(sage)
    canvas.drawString(48,28,'KALEMNY  /  CSEN 503  /  DESIGN REPORT')
    canvas.drawRightString(A4[0]-48,28,str(doc.page))

output = ROOT / 'docs/Design-Report.pdf'
doc = SimpleDocTemplate(str(output),pagesize=A4,rightMargin=48,leftMargin=48,topMargin=42,bottomMargin=55)
doc.build(story,onFirstPage=footer,onLaterPages=footer)
print(output)
