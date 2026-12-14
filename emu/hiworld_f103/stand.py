#!/usr/bin/env python3
"""Live test stand for the Hiworld MT08 canbox firmware (stock or Pajero Box patch) — web UI.

  ~/.local/opt/emu-venv/bin/python -I emu/hiworld_f103/stand.py [--iap build/pjb-mt08.iap] [--stock STOCK.iap]
  open http://localhost:8090

The firmware runs in hwemu (unicorn STM32F103 model) in a background thread. You send head-unit frames
(`5A A5 02 1B item val CS`, i.e. what Teyes sends for `cmd(1,{item,val})`) from the page or over TCP :7720
(lines `1B aa bb` in hex — android/mock-syu-ms forwards the app's CANBUS commands there from the Android
emulator as 10.0.2.2:7720). The page shows the amp-bus frames and the amp state decoded from them
(the same frame format as fw/core/rf_proto), plus what the box sends to the head unit.
Emulation runs slower than real time; all times shown are box (emulated) time.
Vendor code runs only inside the emulator.
"""
import argparse, json, os, socket, socketserver, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(ROOT, 'tools/hiworld_iap'))
import hwemu                                        # noqa: E402
from decode_hiworld_iap import decode               # noqa: E402

FIELDS = ['normal', 'stage', 'live', 'hall', 'PLII movie', 'PLII music']
EQS = ['classic', 'jazz', 'pop', 'rock', 'hip-hop']
POS = ['all', 'front', 'rear']


def rf_ok(f):
    return len(f) >= 2 and ((0xFF - sum(f[:-1]) - (len(f) - 2)) & 0xFF) == f[-1]


class Stand:
    def __init__(self, images, which):
        self.images, self.which = images, which
        self.lock = threading.Lock()
        self.cmdq = []
        self.rx_clients = []          # TCP clients that get box -> HU bytes ("RX hex..." lines)
        self.reset()
        threading.Thread(target=self.loop, daemon=True).start()

    def reset(self, which=None):
        with getattr(self, 'lock', threading.Lock()):
            if which:
                self.which = which
            old = getattr(self, 'e', None)
            self.e = hwemu.Emu(self.images[self.which])
            if old is not None:   # power cycle keeps the flash: PJ4 settings page 0x0801F400 survives
                self.e.uc.mem_write(0x0801F400, bytes(old.uc.mem_read(0x0801F400, 0x400)))
            self.e.amp_frames = []
            self.seen = self.seen_hu = 0
            self.frames, self.hu, self.log = [], [], []
            self.amp = {'vol': None, 'fader': None, 'balance': None, 'bass': None, 'treble': None, 'mid': None,
                        'sub': None, 'field': None, 'eq': None, 'pos': None, 'vol_from': None, 'tone_from': None}
            self.halted = None
            self.cur, self.t0, self.last = [], None, None
            self.note('box powered on, firmware: %s' % self.which)

    def note(self, s):
        self.log.append((round(self.ms()), s))
        del self.log[:-60]

    def ms(self):
        return self.e.cycles / hwemu.CPU_HZ * 1e3

    def send(self, cmd, data, src='web'):
        with self.lock:
            self.cmdq.append((cmd, list(data), src))

    def decode(self, f):
        a, h = self.amp, f[0]
        if not rf_ok(f):
            return
        if h & 15 == 1 and len(f) == 6:
            a.update(vol=f[1], fader=f[2], balance=f[3], vol_from='%02X' % h)
        elif h & 15 == 3 and len(f) == 6:
            a.update(bass=f[1] >> 4, treble=f[1] & 15, mid=f[2] >> 4, sub=f[3] >> 4, field=f[3] & 15,
                     eq=f[4] >> 4, pos=f[4] & 15, tone_from='%02X' % h)

    def pump(self):
        out = self.e.out['U1']
        for cyc, b in out[self.seen:]:
            t = cyc / hwemu.CPU_HZ * 1e3
            if self.last is not None and t - self.last > 1.5 and self.cur:
                self.close_frame()
            if not self.cur:
                self.t0 = t
            self.cur.append(b & 0xFF)
            self.last = t
        self.seen = len(out)
        if self.cur and self.ms() - self.last > 1.5:
            self.close_frame()
        hu = self.e.out['U2']
        new = [b & 0xFF for _, b in hu[self.seen_hu:]]
        self.hu.extend(new)
        self.seen_hu = len(hu)
        if new:   # forward to mock-syu-ms: the real com.syu.ms hands raw UART chunks to the app (CANBUS 1019)
            line = ('RX ' + ' '.join('%02X' % b for b in new) + '\n').encode()
            for w in list(self.rx_clients):
                try:
                    w.write(line); w.flush()
                except OSError:
                    self.rx_clients.remove(w)
        del self.hu[:-400]

    def close_frame(self):
        f = bytes(self.cur)
        self.cur = []
        self.frames.append((round(self.t0, 1), f.hex(' ').upper(), rf_ok(f)))
        del self.frames[:-80]
        self.decode(f)

    def loop(self):
        while True:
            with self.lock:
                if self.halted:
                    pass
                else:
                    for cmd, data, src in self.cmdq:
                        self.e.send_hu(hwemu.hu_frame(cmd, data))
                        self.note('%s → box: 5A A5 %02X %02X %s' % (src, len(data), cmd, ' '.join('%02X' % d for d in data)))
                    self.cmdq = []
                    try:
                        self.e.run_ms(10, chunk=1000)
                    except RuntimeError as ex:
                        self.halted = str(ex)
                        self.note('box stopped: %s (E0 → bootloader / reset). Press "Power cycle".' % ex)
                    self.pump()
            if self.halted:
                time.sleep(0.1)

    def state(self):
        with self.lock:
            hu = []
            b = self.hu
            i = 0
            while i + 3 < len(b):   # split 5A A5 LEN CMD DATA CS
                if b[i] == 0x5A and b[i + 1] == 0xA5 and i + 5 + b[i + 2] <= len(b):
                    n = b[i + 2]
                    hu.append(' '.join('%02X' % x for x in b[i:i + 5 + n]))
                    i += 5 + n
                else:
                    i += 1
            return {'firmware': self.which, 'box_ms': round(self.ms()), 'halted': self.halted,
                    'amp': self.amp, 'frames': self.frames[-40:], 'hu': hu[-12:], 'log': self.log[-25:],
                    'names': {'field': FIELDS, 'eq': EQS, 'pos': POS}}


PAGE = r'''<!DOCTYPE html><html><head><meta charset="utf-8"><title>MT08 stand</title>
<style>
body{background:#000;color:#fff;font:15px -apple-system,system-ui,sans-serif;margin:0;padding:20px}
h1{font-size:20px;margin:0 0 4px} .sub{color:#8e8e93;margin-bottom:16px}
.grid{display:grid;grid-template-columns:420px 1fr 1fr;gap:16px}
.card{background:#1c1c1e;border-radius:12px;padding:14px}
.card h2{font-size:13px;color:#8e8e93;text-transform:uppercase;letter-spacing:.04em;margin:0 0 10px}
.row{display:flex;align-items:center;gap:10px;margin:8px 0} .row label{width:110px;color:#c7c7cc}
.row input[type=range]{flex:1;accent-color:#0a84ff} .row .v{width:80px;text-align:right;font-variant-numeric:tabular-nums}
button{background:#2c2c2e;color:#fff;border:0;border-radius:8px;padding:10px 14px;font-size:14px;margin:4px 4px 0 0;cursor:pointer}
button.p{background:#0a84ff} button.w{background:#3a1d1d;color:#ff6961}
pre{font:12px ui-monospace,Menlo,monospace;margin:0;white-space:pre-wrap;line-height:1.45}
.bad{color:#ff453a} .t{color:#8e8e93} .k{display:grid;grid-template-columns:auto 1fr;gap:4px 14px}
.k b{font-weight:500;font-variant-numeric:tabular-nums} .halt{color:#ff9f0a}
select{background:#2c2c2e;color:#fff;border:0;border-radius:8px;padding:8px}
</style></head><body>
<h1>Hiworld MT08 — firmware stand</h1>
<div class="sub" id="hdr"></div>
<div class="grid">
 <div class="card"><h2>Head unit → box: cmd(1,{item,value}) = 1B item value</h2><div id="ctl"></div>
  <div style="margin-top:10px">
   <button onclick="cmd(0xAF,0x5A)">Restore stock (AF 5A)</button>
   <button onclick="raw(0x1B,[5,1])">Stock-screen 1B 05 01</button>
   <button class="w" onclick="raw(0xE0,[0])">E0 (enter bootloader)</button>
  </div>
  <div style="margin-top:10px">
   <select id="fw"><option value="patched">patched (Pajero Box)</option><option value="stock">stock H1H2MT083A</option></select>
   <button class="p" onclick="power()">Power cycle box</button>
  </div>
 </div>
 <div class="card"><h2>Amp state (decoded from bus)</h2><div class="k" id="amp"></div>
  <h2 style="margin-top:16px">Log</h2><pre id="log"></pre></div>
 <div class="card"><h2>Amp bus (USART1 14000 8E1), newest last</h2><pre id="bus"></pre>
  <h2 style="margin-top:16px">Box → head unit (USART2)</h2><pre id="hu"></pre></div>
</div>
<script>
const items=[[0xA0,'Volume',0,45,35],[0xA1,'Fader',0,22,11],[0xA2,'Balance',0,22,11],[0xA3,'Bass',0,12,6],
 [0xA4,'Treble',0,12,6],[0xA5,'Mid',0,12,6],[0xA6,'Subwoofer',0,5,4],[0xA7,'Sound field',0,5,0],
 [0xA8,'Amp EQ',0,4,0],[0xA9,'PLII position',0,2,0]];
const ctl=document.getElementById('ctl');
for(const [it,n,lo,hi,def] of items){const r=document.createElement('div');r.className='row';
 r.innerHTML=`<label>${n} <span class=t>${it.toString(16).toUpperCase()}</span></label><input type=range min=${lo} max=${hi} value=${def}><span class=v>${def}</span>`;
 const inp=r.querySelector('input'),v=r.querySelector('.v');let tm=null;
 inp.oninput=()=>{v.textContent=inp.value;clearTimeout(tm);tm=setTimeout(()=>cmd(it,+inp.value),60)};ctl.appendChild(r)}
function post(u,b){return fetch(u,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b)})}
function cmd(i,v){post('/api/cmd',{cmd:0x1B,data:[i,v]})}
function raw(c,d){post('/api/cmd',{cmd:c,data:d})}
function power(){post('/api/power',{firmware:document.getElementById('fw').value})}
async function tick(){try{const s=await (await fetch('/api/state')).json();const a=s.amp,N=s.names;
 document.getElementById('hdr').innerHTML=`firmware <b>${s.firmware}</b> · box time ${(s.box_ms/1000).toFixed(1)} s`+(s.halted?` · <span class=halt>stopped: ${s.halted}</span>`:'');
 const f=(x,l)=>x==null?'—':(l?l[x]??x:x);
 document.getElementById('amp').innerHTML=[['Volume',f(a.vol)+' / 45'],['Fader',a.fader==null?'—':(a.fader-11>0?'front +':a.fader-11<0?'rear ':'centre ')+(a.fader==11?'':Math.abs(a.fader-11))],
  ['Balance',a.balance==null?'—':(a.balance-11>0?'left +':a.balance-11<0?'right ':'centre ')+(a.balance==11?'':Math.abs(a.balance-11))],
  ['Bass',f(a.bass)],['Treble',f(a.treble)],['Mid',f(a.mid)],['Subwoofer',f(a.sub)+' / 5'],['Sound field',f(a.field,N.field)],
  ['Amp EQ',f(a.eq,N.eq)],['PLII position',f(a.pos,N.pos)],['vol frame from',a.vol_from?'addr '+a.vol_from[0]+'x':'—'],['tone frame from',a.tone_from?'addr '+a.tone_from[0]+'x':'—']]
  .map(([k,v])=>`<span class=t>${k}</span><b>${v}</b>`).join('');
 document.getElementById('bus').innerHTML=s.frames.map(([t,h,ok])=>`<span class=t>${(t/1000).toFixed(3).padStart(8)}</span>  <span class="${ok?'':'bad'}">${h}${ok?'':'  (bad CS)'}</span>`).join('\n');
 document.getElementById('hu').textContent=s.hu.join('\n');
 document.getElementById('log').textContent=s.log.map(([t,m])=>(t/1000).toFixed(2).padStart(7)+'  '+m).join('\n');
}catch(e){} setTimeout(tick,300)}
tick();
</script></body></html>'''


def make_handler(stand):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def reply(self, code, body, ctype='application/json'):
            b = body.encode() if isinstance(body, str) else body
            self.send_response(code)
            self.send_header('Content-Type', ctype)
            self.send_header('Content-Length', str(len(b)))
            self.end_headers()
            self.wfile.write(b)

        def do_GET(self):
            if self.path == '/':
                self.reply(200, PAGE, 'text/html; charset=utf-8')
            elif self.path == '/api/state':
                self.reply(200, json.dumps(stand.state()))
            else:
                self.reply(404, '{}')

        def do_POST(self):
            n = int(self.headers.get('Content-Length', 0))
            try:
                req = json.loads(self.rfile.read(n) or b'{}')
                if self.path == '/api/cmd':
                    data = [int(x) & 0xFF for x in req.get('data', [])][:16]
                    stand.send(int(req['cmd']) & 0xFF, data)
                elif self.path == '/api/power':
                    fw = req.get('firmware')
                    stand.reset(fw if fw in stand.images else None)
                else:
                    return self.reply(404, '{}')
                self.reply(200, '{"ok":true}')
            except (ValueError, KeyError, TypeError) as ex:
                self.reply(400, json.dumps({'error': str(ex)}))
    return H


def tcp_server(stand, port):
    class T(socketserver.StreamRequestHandler):
        def handle(self):
            stand.note('TCP client connected: %s' % self.client_address[0])
            with stand.lock:
                stand.rx_clients.append(self.wfile)
            for line in self.rfile:
                p = line.decode(errors='replace').split()
                try:
                    if p and p[0].upper() == '1B' and len(p) == 3:
                        stand.send(0x1B, [int(p[1], 16) & 0xFF, int(p[2], 16) & 0xFF], 'app')
                    elif p and p[0] == '1015':
                        stand.note('app → Teyes: cmd(1015,{%s}) (amp-volume mode; Teyes-side only)' % ','.join(p[1:]))
                except ValueError:
                    pass
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    srv = socketserver.ThreadingTCPServer(('127.0.0.1', port), T)
    srv.daemon_threads = True
    threading.Thread(target=srv.serve_forever, daemon=True).start()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--iap', default=os.path.join(ROOT, 'fw/hiworld_mt08_patch/build/pjb-mt08.iap'))
    ap.add_argument('--stock', default=os.path.expanduser('~/Downloads/3416-H1H2MT083A-250722.iap'))
    ap.add_argument('--port', type=int, default=8090)
    ap.add_argument('--tcp', type=int, default=7720)
    a = ap.parse_args()
    images = {}
    for name, path in (('patched', a.iap), ('stock', a.stock)):
        if os.path.exists(path):
            images[name] = decode(open(path, 'rb').read())[2]
    if not images:
        sys.exit('no firmware found (build fw/hiworld_mt08_patch first, or pass --iap/--stock)')
    stand = Stand(images, 'patched' if 'patched' in images else 'stock')
    tcp_server(stand, a.tcp)
    srv = ThreadingHTTPServer(('127.0.0.1', a.port), make_handler(stand))
    print('MT08 stand: http://localhost:%d   (app/mock-syu-ms TCP :%d)   firmware: %s' % (
        a.port, a.tcp, ', '.join(images)))
    srv.serve_forever()


if __name__ == '__main__':
    main()
