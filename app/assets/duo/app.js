// Oberfläche von Port. Eine Seite, drei Rollen: „oben“ (Startseite), „unten“ (Menü) und „allein“ (beides auf einem Bildschirm).
// Die Gegenstelle „Native“ steht in Pane.java. Die Bosse stehen in daten.js.
const N = window.Native, $ = i => document.getElementById(i), me = Math.random().toString(36).slice(2), HOST = 'https://intern.port/';
const esc = s => String(s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';'), zahl = x => String(x).replace('.', ',');
const J = (s, d) => { try { return JSON.parse(s) || d } catch (e) { return d } };

const NEU = n => ({ id: 'g' + Date.now().toString(36), n, t: '', path: '', exe: '', gid: 0, proj: '', drm: 0, res: '1280x720', cap: 30, tune: 1, scale: 100,
  goals: [], notes: '', pins: [], map: 0, z: 100, runs: [] });
const CV = { ...NEU('Code Vein'), id: 'codevein', guide: 1, cur: 0, tries: {}, done: {}, bn: {} };
const ART = {  // Voreinstellungen: Auflösung, Bildrate, Grafikstufe und 3D-Auflösung (die letzten beiden nur bei Unreal-Spielen)
  schoen: ['Schön', '900p, 30 FPS', { res: '1600x900', cap: 30, tune: 0, scale: 100 }],
  mitte: ['Ausgewogen', '720p, 30 FPS', { res: '1280x720', cap: 30, tune: 1, scale: 100 }],
  flott: ['Flüssig', 'bis 60 FPS', { res: '1280x720', cap: 60, tune: 2, scale: 70 }],
  spar: ['Sparsam', 'kühl, leise', { res: '960x540', cap: 30, tune: 2, scale: 85 }]
};

let st = { games: [CV], sel: 'codevein' }, S = { phase: 'leer' }, acc = {}, role = location.hash.slice(1) || 'allein';
let view = 'tab', tab = 'spiel', ph = 0, pin = false, sure = '', mehr = false, dir = '', bdir = '', fl = {}, pk = null, cp = null, mess = null, opad = 0, last = '';
const g = () => st.games.find(x => x.id === st.sel) || st.games[0];
function laden() { const o = J(N.load()); if (o && Array.isArray(o.games) && o.games.length) st = o }
function save(redraw = true) { N.save(JSON.stringify(st)); N.sync(me); if (redraw) draw() }
function sync(who) { if (who === me) return; laden(); draw() }
let tt; function toast(s) { const t = $(role === 'oben' ? 'otoast' : 'toast'); t.textContent = s; t.hidden = false; clearTimeout(tt); tt = setTimeout(() => t.hidden = true, 4500) }

const fertig = x => x.t === 'exe' || x.t === 'steam';
const laeuft = () => ['boot', 'spiel', 'pause'].includes(S.phase);
const brauchtSteam = x => x.t === 'steam' ? !acc.konto : x.t === 'exe' && x.drm && !acc.konto;
const label = x => !fertig(x) ? 'Noch nicht eingerichtet' : x.t === 'steam' ? 'Steam' : x.exe.split('/').pop();
function play() {
  const x = g(); if (!fertig(x)) { view = 'art'; return draw() }
  if (x.t === 'steam' && !acc.konto) return toast('Melde dich zuerst bei Steam an.');
  S.phase = 'start'; N.play(JSON.stringify(x)); draw(); setTimeout(tick, 400);
}

// ---------- Uhr und Messwerte
function tick() {
  const alt = S.phase; S = J(N.status(), S); const d = new Date(), uhr = d.getHours() + ':' + String(d.getMinutes()).padStart(2, '0');
  if (role === 'oben') $('ostat').textContent = `${uhr}   Akku ${S.bat} %${S.laedt ? ', lädt' : ''}`;
  else $('stat').innerHTML = `<span><b>${uhr}</b></span><span>Akku <b>${S.bat} %</b></span>` + (S.chip ? `<span class="${S.chip >= 85 ? 'heiss' : ''}">Chip <b>${S.chip} °C</b></span>` : '') + `<span>RAM frei <b>${zahl(S.ram)} GB</b></span>`;
  if (alt !== S.phase) { if (alt === 'laufzeit' || S.phase === 'leer') konto(); if (!laeuft() && tab === 'tasten') tab = 'spiel'; if (S.phase === 'spiel' && alt !== 'pause') { view = 'tab' } draw() }
  else if (role !== 'oben' && view === 'tab' && tab === 'spiel' && S.phase === 'spiel') werte();
  if (mess && S.phase !== 'spiel') mess = null;
  if (mess && Date.now() > mess.bis) { const r = J(N.measureEnd(), {}), x = g(); mess = null; if (r.fps > 0) { x.runs.unshift({ n: kurz(x), f: r.fps, l: r.low }); x.runs = x.runs.slice(0, 12); toast(`Gemessen: ${zahl(r.fps)} FPS im Schnitt`); save() } else { toast('Keine Bilder gezählt. Versuch es im laufenden Spiel noch einmal.'); draw() } }
}
const kurz = x => x.res.split('x')[1] + 'p' + (x.proj ? ', ' + ['Original', 'Sparsam', 'Minimal'][x.tune] + (x.scale < 100 ? ', 3D ' + x.scale + ' %' : '') : '');
function werte() { if (!$('fps')) return; $('fps').textContent = zahl(S.fps || 0); $('cpu').textContent = S.cpu == null ? '–' : S.cpu + ' %'; $('gpu').textContent = S.gpu == null ? '–' : S.gpu + ' %'; $('chip').textContent = S.chip ? S.chip + ' °C' : '–'; if ($('mrest') && mess) $('mrest').textContent = Math.max(0, Math.ceil((mess.bis - Date.now()) / 1000)) + ' s' }
const konto = () => acc = J(N.steam(), {});

// ---------- Ansichten unten
const V = {
  spiel() {
    const x = g(), p = S.phase;
    if (p === 'start' || p === 'boot') return `<div class="karte"><h2 style="margin-top:0">${esc(x.n)} wird gestartet</h2><div class="balken lauf"><i></i></div><p>Beim ersten Mal lädt die App den Windows-Teil aus dem Internet und richtet ihn ein. Das kann einige Minuten dauern. Was gerade passiert, steht auf dem anderen Bildschirm.</p></div><button data-a="quit">Abbrechen</button>`;
    if (p === 'pause') return `<div class="karte"><h2 style="margin-top:0">Angehalten</h2><p>Das Spiel steht still, auch mitten im Kampf.</p></div><button class="go big" data-a="weiter">Weiterspielen</button><p></p><button data-a="ende">${sure === 'ende' ? 'Wirklich beenden?' : 'Spiel beenden'}</button>`;
    if (p === 'spiel') return `<div class="fps"><b id="fps">${zahl(S.fps || 0)}</b><span>Bilder pro Sekunde</span></div><div class="werte"><div><small>Prozessor</small><b id="cpu"></b></div><div><small>Grafikchip</small><b id="gpu"></b></div><div><small>Chip</small><b id="chip"></b></div></div>
      <div class="row"><button data-a="pause" style="flex:1">Pause</button><button data-a="mess" style="flex:1" ${mess ? 'disabled' : ''}>${mess ? 'Misst noch <span id="mrest"></span>' : '30 s messen'}</button><button data-a="ende" style="flex:1">${sure === 'ende' ? 'Wirklich?' : 'Beenden'}</button></div>${liste(x)}`;
    if (p === 'laufzeit') return `<div class="karte"><p>Auf dem anderen Bildschirm ist die Spielebibliothek offen. Dort meldest du dich bei Steam an und lädst Spiele herunter.</p></div><button class="go big" data-a="quit">Fertig, zurück zur Startseite</button>` + steamliste();
    if (!fertig(x)) return `<div class="karte"><p><b>So geht es los:</b> Kopiere den ganzen Spielordner von deinem PC auf den Thor, nicht nur die EXE. Dann zeigst du der App, wo er liegt.</p></div><button class="go big" data-a="art">${esc(x.n)} einrichten</button>`;
    return (brauchtSteam(x) ? `<div class="karte tipp"><p><b>Dieses Spiel gehört zu Steam.</b> Melde dich einmal mit deinem Konto an, sonst startet es wegen des Kopierschutzes wahrscheinlich nicht.</p><button data-a="lib">Bei Steam anmelden</button></div>` : '') +
      `<button class="go big" data-a="play">Starten</button><h2>Leistung</h2><div class="seg">${Object.entries(ART).map(([k, v]) => `<button data-a="art1" data-i="${k}" aria-pressed="${Object.entries(v[2]).every(([a, b]) => x[a] === b)}">${v[0]}<small>${v[1]}</small></button>`).join('')}</div>` +
      (mehr ? einzeln(x) : '<button data-a="mehr">Einzeln einstellen</button>') + liste(x) + (x.proj ? staende(x) : '') +
      `<h2>Mehr</h2><div class="row"><button data-a="lib">${acc.konto ? 'Steam-Bibliothek' : 'Bei Steam anmelden'}</button><button data-a="art">Neu einrichten</button><button data-a="opt">Optionen</button></div>`;
  },
  ziele() { const x = g(); return `<div role="textbox" class="feld leer" data-a="neuziel" style="margin-bottom:10px">Neues Ziel eintippen</div>` + (x.goals.map((t, i) => `<div class="zwei"><button class="ck weg ${t.d ? 'on' : ''}" data-a="ziel" data-i="${i}">${esc(t.t)}</button><button data-a="zielweg" data-i="${i}" aria-label="Ziel löschen">×</button></div>`).join('') || '<p>Noch keine Ziele. Trag ein, was du als Nächstes vorhast.</p>') },
  notiz() { const x = g(); return `<div role="textbox" class="feld ${x.notes ? '' : 'leer'}" id="notiz" data-a="notiz">${esc(x.notes) || 'Wo warst du zuletzt? Wer wollte was? Antippen zum Schreiben.'}</div>` },
  karte() {
    const x = g(); if (!x.map) return '<p>Leg hier ein Kartenbild ab, zum Beispiel einen Screenshot der Karte im Spiel.</p><button class="go" data-a="bilder">Bild auswählen</button>';
    return `<div id="mapbox"><div id="mapin" style="width:${x.z}%"><img src="${HOST}karte/${x.id}?${x.map}" alt="Karte">${x.pins.map((p, i) => `<button class="pin" data-a="pinweg" data-i="${i}" aria-label="Markierung" style="left:${p[0]}%;top:${p[1]}%"></button>`).join('')}</div></div>
    <div class="mt"><button data-a="zi" aria-label="Größer">+</button><button data-a="zo" aria-label="Kleiner">−</button><button data-a="pin" aria-pressed="${pin}">Markieren</button><button data-a="bilder">Bild ändern</button></div>`;
  },
  boss() {
    const x = g(), b = B[x.cur], names = Object.keys(b[3]); if (ph >= names.length) ph = 0; const d = b[3][names[ph]].map(r => 100 - r), m = Math.max(...d), w = T.filter((t, i) => d[i] === m);
    return `<div class="bh"><button data-a="bp" aria-label="Voriger Boss">‹</button><div><h1>${b[1]}</h1><small>${b[2]}</small></div><button data-a="bn" aria-label="Nächster Boss">›</button></div>
    ${names.length > 1 ? `<div class="row" style="justify-content:center;margin-top:6px">${names.map((n, i) => `<button data-a="ph" data-i="${i}" aria-pressed="${i === ph}">${n}</button>`).join('')}</div>` : ''}
    <div id="vials">${d.map((q, i) => `<div class="v ${q === m ? 'top' : ''}"><b>${q} %</b><div class="glass"><i style="height:${q / 1.4}%"></i></div><span>${T[i]}</span></div>`).join('')}</div>
    <p style="text-align:center"><b>${w.length > 1 ? 'Am besten wirken' : 'Am besten wirkt'} ${w.join(', ').replace(/, ([^,]*)$/, ' und $1')}</b></p><p>${b[4]}</p>
    <div class="row"><span>Versuche</span><button data-a="tm" aria-label="Einen abziehen">−</button><b>${x.tries[b[0]] || 0}</b><button data-a="tp" aria-label="Einen zählen">+</button><button data-a="bd" style="margin-left:auto" aria-pressed="${!!x.done[b[0]]}">${x.done[b[0]] ? 'Besiegt' : 'Als besiegt markieren'}</button></div>
    <p></p><div role="textbox" class="feld ${x.bn[b[0]] ? '' : 'leer'}" data-a="bnotiz">${esc(x.bn[b[0]] || 'Notiz zu diesem Boss')}</div><p><small>100 % ist normaler Schaden. Resistenzen nach kosgames.com, Tipps nach gamepur.com.</small></p>`;
  },
  tasten() { return `<div id="pad">Maus: hier wischen<br>Antippen klickt</div><div class="tk"><button data-k="L" style="grid-column:span 2">Linke Maustaste</button><button data-k="R" style="grid-column:span 2">Rechte Maustaste</button><button data-a="tippen" style="grid-column:span 2">Text tippen</button>
    ${[['ESC', 'Esc'], ['TAB', 'Tab'], ['ENTER', 'Enter'], ['SPACE', 'Leer'], ['SHIFT_L', 'Shift'], ['CTRL_L', 'Strg'], ['LEFT', '←'], ['UP', '↑'], ['DOWN', '↓'], ['RIGHT', '→'], ['F4', 'F4'], ['F11', 'F11']].map(k => `<button data-k="${k[0]}">${k[1]}</button>`).join('')}</div>` },
  // Einrichten
  art() { const x = g(); return `<button class="li" data-a="kexe"><b>Spielordner mit EXE</b>Der Ordner liegt schon auf dem Gerät oder der SD-Karte.</button><button class="li" data-a="ksteam"><b>Spiel aus Steam</b>${acc.konto ? 'Mit deinem Konto heruntergeladen.' : 'Anmelden und direkt auf dem Gerät herunterladen.'}</button>` + (x.t ? '' : `<p><small>Hast du die Steam-Version auf dem PC, kannst du auch ihren Ordner kopieren. Melde dich dann zusätzlich bei Steam an.</small></p>`) },
  ordner() {
    if (!N.canRead()) return '<p>Damit die App deinen Spielordner findet und starten kann, braucht sie Zugriff auf alle Dateien. Die Einstellung öffnet sich auf dem anderen Bildschirm.</p><button class="go" data-a="ask">Zugriff erlauben</button>';
    fl = J(N.list(dir, false), {});
    return (fl.files || []).map((f, i) => `<button class="li exe" data-a="exe" data-i="${i}"><b>${esc(f.split('/').pop())}</b>Diese EXE starten</button>`).join('') + (fl.dirs || []).map((f, i) => `<button class="li" data-a="dir" data-i="${i}">${dir ? esc(f.split('/').pop()) : i ? 'SD-Karte' : 'Interner Speicher'}</button>`).join('') || '<p>Hier liegen keine Ordner und keine EXE-Dateien.</p>';
  },
  pruefen() {
    if (cp) return `<h2>Wird in die App kopiert</h2><div class="balken"><i style="width:${cp.p}%"></i></div><p><b>${cp.p} %</b>, ${cp.t}</p><p><small>${esc(cp.f)}</small></p><p>Lass die App so lange offen.</p><button data-a="stopcopy">Abbrechen</button>`;
    const i = pk.info, q = n => zahl((n / 1073741824).toFixed(1)) + ' GB';
    return `<p>Wähle den obersten Ordner, der <b>nur dieses Spiel</b> enthält:</p>` + pk.dirs.map((d, k) => `<button class="ck ${k === pk.i ? 'on' : ''}" data-a="root" data-i="${k}"><span><b>${esc(d.split('/').pop())}</b><small>${esc(d)}</small></span></button>`).join('') +
      `<p>Gestartet wird <b>${esc(rel())}</b></p>` + (!i ? '<p>Ordner wird angesehen …</p>' : `<p>Größe ${q(i.size)}, in der App frei ${q(i.free)}</p>` + (i.drm && !acc.konto ? '<div class="karte tipp"><p>Das Spiel benutzt Steam. Nach dem Einrichten solltest du dich einmal anmelden.</p></div>' : '') +
      `<button class="go big" data-a="nimm" data-i="1" ${i.free < i.size + 1073741824 ? 'disabled' : ''}>In die App kopieren</button><p><small>Empfohlen: lädt am schnellsten und läuft am stabilsten. ${i.free < i.size + 1073741824 ? 'Dafür ist gerade zu wenig Platz frei.' : 'Den alten Ordner kannst du danach selbst löschen.'}</small></p><button data-a="nimm" data-i="0">Ordner dort lassen</button><p><small>Spart Platz, kann aber länger laden.</small></p>`);
  },
  steam() { return `<div class="karte"><p>${acc.konto ? 'Lade das Spiel in der Bibliothek herunter. Danach erscheint es hier.' : 'Melde dich auf dem anderen Bildschirm bei Steam an und lade dein Spiel dort herunter. Danach erscheint es hier.'}</p><button class="go" data-a="lib">${acc.konto ? 'Steam-Bibliothek öffnen' : 'Bei Steam anmelden'}</button></div>` + steamliste() },
  spiele() { return st.games.map((x, i) => `<button class="li" data-a="wahl" data-i="${i}"><b>${esc(x.n)}</b>${esc(label(x))}</button>`).join('') + '<button class="go" data-a="neu" style="width:100%">Spiel hinzufügen</button>' },
  opt() { const x = g(); return `<div class="row"><button data-a="dim">Diesen Bildschirm abdunkeln</button>${S.zwei ? '<button data-a="swap">Bildschirme tauschen</button>' : ''}</div><h2>${esc(x.n)}</h2><div class="row"><button data-a="name">Umbenennen</button><button data-a="weg">${sure === 'weg' ? 'Eintrag wirklich entfernen?' : 'Aus der Liste entfernen'}</button></div><p><small>Die Spieldateien bleiben dabei liegen.</small></p>
    <h2>Über die App</h2><p>Der Windows-Teil ist GameNative 1.4.3 (GPL-3.0), leicht angepasst: ohne Werbung, Update-Hinweis und Nutzungsstatistik. Der Quellcode liegt auf github.com/Marukix3/port. Port gehört nicht zu GameNative, Steam oder Bandai Namco.</p>` },
  bilder() {
    if (!N.canRead()) return V.ordner(); fl = J(N.list(bdir, true), {});
    return (fl.files || []).length || (fl.dirs || []).length ? `<div class="bilder">${(fl.files || []).slice(0, 60).map((f, i) => `<button data-a="bild" data-i="${i}" aria-label="${esc(f.split('/').pop())}" style="background-image:url('${HOST}bild/${encodeURIComponent(f)}')"></button>`).join('')}</div><p></p>` + (fl.dirs || []).map((f, i) => `<button class="li" data-a="bdir" data-i="${i}">${bdir ? esc(f.split('/').pop()) : i ? 'SD-Karte' : 'Interner Speicher'}</button>`).join('') : '<p>Hier liegen keine Bilder.</p>';
  }
};
const TITEL = { art: 'Woher kommt das Spiel?', ordner: 'Wo liegt das Spiel?', pruefen: 'Spielordner', steam: 'Spiel aus Steam', spiele: 'Deine Spiele', opt: 'Optionen', bilder: 'Kartenbild' };
const steamliste = () => (acc.spiele || []).length ? '<h2>Heruntergeladen</h2>' + acc.spiele.map((s, i) => `<button class="li exe" data-a="snimm" data-i="${i}"><b>${esc(s.n)}</b>Übernehmen</button>`).join('') : '';
const seg = (t, k, l) => `<p style="margin-bottom:2px">${t}</p><div class="seg">${l.map(([v, n]) => `<button data-a="set" data-i="${k}|${v}" aria-pressed="${String(g()[k]) === String(v)}">${n}</button>`).join('')}</div>`;
const einzeln = x => seg('Auflösung', 'res', [['960x540', '540p'], ['1280x720', '720p'], ['1600x900', '900p'], ['1920x1080', '1080p']]) + seg('Höchste Bildrate', 'cap', [[30, '30'], [40, '40'], [60, '60'], [0, 'Frei']]) +
  (x.proj ? seg('Grafik im Spiel', 'tune', [[0, 'Original'], [1, 'Sparsam'], [2, 'Minimal']]) + seg('3D-Auflösung, Schrift bleibt scharf', 'scale', [[100, '100 %'], [85, '85 %'], [70, '70 %'], [50, '50 %']]) : '') + '<p><small>Gilt ab dem nächsten Start. Ruckelt es, senke zuerst die Grafik, dann die 3D-Auflösung.</small></p>';
function liste(x) { if (!x.runs.length) return ''; const m = Math.max(...x.runs.map(r => r.f)); return '<h2>Gemessen</h2>' + x.runs.map((r, i) => `<div class="run ${r.f === m ? 'top' : ''}"><div><span>${esc(r.n)}<b>${zahl(r.f)} FPS</b></span><i style="width:${r.f / m * 100}%"></i></div><button data-a="runweg" data-i="${i}" aria-label="Messung löschen" style="padding:0">×</button></div>`).join('') }
function staende(x) { const l = J(N.backups(JSON.stringify(x)), []); return `<h2>Spielstände</h2><div class="row"><button data-a="sichern">Jetzt sichern</button></div>` + l.slice(0, 4).map(n => `<div class="zwei" style="margin-top:8px"><span style="align-self:center">${esc(n)}</span><button data-a="holen" data-i="${esc(n)}">${sure === n ? 'Wirklich?' : 'Zurückholen'}</button></div>`).join('') + (l.length ? '' : '<p><small>Sicherungen landen in Dokumente/Port-Spielstände.</small></p>') }

// ---------- Zeichnen
function draw() {
  $('oben').hidden = role !== 'oben'; $('unten').hidden = role === 'oben'; document.body.className = role; if (role === 'oben') return obenauf();
  const x = g(), key = view + tab + x.id + S.phase, y = $('m').scrollTop, t = view === 'tab';
  $('head').innerHTML = (t ? '' : '<button data-a="back" aria-label="Zurück">‹</button>') + `<h1>${esc(t ? x.n : TITEL[view])}</h1>` + (t && !laeuft() && S.phase !== 'start' ? '<button data-a="spiele">Spiele</button>' : t && S.phase === 'spiel' && tab !== 'spiel' ? '<button data-a="pause">Pause</button>' : t && S.phase === 'pause' && tab !== 'spiel' ? '<button class="go" data-a="weiter">Weiter</button>' : '');
  $('m').className = t && tab === 'spiel' && S.phase === 'leer' ? 'start' : ''; $('m').innerHTML = V[t ? tab : view](); $('m').scrollTop = key === last ? y : 0; last = key; $('kb').hidden = !E;
  $('nav').innerHTML = !t || E ? '' : [['spiel', 'Spiel'], ['ziele', 'Ziele'], ['notiz', 'Notizen'], ['karte', 'Karte'], ...(x.guide ? [['boss', 'Bosse']] : []), ...(laeuft() ? [['tasten', 'Tasten']] : [])].map(n => `<button data-a="tab" data-i="${n[0]}" ${n[0] === tab ? 'aria-current="page"' : ''}>${n[1]}</button>`).join('');
  werte(); if (E) feld();
}
function obenauf() {
  const x = g(), start = S.phase === 'start', b = [];
  $('oname').textContent = x.n;
  $('otext').textContent = start ? 'Wird vorbereitet …' : !fertig(x) ? 'Richte das Spiel auf dem anderen Bildschirm ein. Dort wählst du den Ordner mit der EXE.' : brauchtSteam(x) ? 'Das Spiel gehört zu Steam. Melde dich einmal an, dann kann es losgehen.' : 'Bereit. ' + kurz(x) + (x.cap ? ', höchstens ' + x.cap + ' FPS' : '');
  if (!start) { const q = brauchtSteam(x); if (q) b.push(['lib', 'Bei Steam anmelden', 1]); if (fertig(x)) b.push(['play', 'Starten', !q]); if (st.games.length > 1) b.push(['naechst', 'Anderes Spiel']) }
  if (opad >= b.length) opad = 0;
  $('oknopf').innerHTML = b.map((k, i) => `<button data-a="${k[0]}" class="${k[2] ? 'go' : ''} ${i === opad ? 'wahl' : ''}">${k[1]}</button>`).join('');
}
/** Controller auf der Startseite */
function pad(k) {
  if (role === 'unten') return; if (role === 'allein') { if (k === 'ok' && view === 'tab' && tab === 'spiel' && S.phase === 'leer') play(); return }
  const b = $('oknopf').children; if (!b.length) return;
  if (k === 'ok') b[opad].click(); else { opad = (opad + (k === 'links' || k === 'hoch' ? b.length - 1 : 1)) % b.length; obenauf() }
}

// ---------- Eigene Tastatur: Das Menü nimmt dem Spiel nie den Tastenfokus weg, deshalb gibt es hier keine Android-Tastatur
let E = null, gross = true, zeichen = false;
const REIHEN = [['1234567890', 'qwertzuiopü', 'asdfghjklöä', 'yxcvbnmß'], ['1234567890', '!?.,:;-()/', '"\'+=%&#*@€', '_<>[]°§~|']];
function tippen(o) { $('toast').hidden = true; E = { v: '', c: 0, max: 400, ...o }; E.c = E.v.length; gross = !E.v; zeichen = false; draw(); tastatur(); const f = document.querySelector('.feld.an'); if (f) f.scrollIntoView({ block: 'nearest' }) }
function tastatur() {
  const r = REIHEN[+zeichen], k = c => `<button data-t="${esc(c)}">${esc(gross && !zeichen ? c === 'ß' ? 'ß' : c.toUpperCase() : c)}</button>`;
  $('kb').innerHTML = r.map((z, i) => '<div>' + (i === 3 ? `<button class="w" data-t="gross">${gross ? '⇩' : '⇧'}</button>` : '') + [...z].map(k).join('') + (i === 3 ? '<button class="w" data-t="weg">⌫</button>' : '') + '</div>').join('') +
    `<div><button class="w" data-t="zeichen">${zeichen ? 'abc' : '!?&'}</button><button data-t=",">,</button><button class="l" data-t=" ">Leer</button><button data-t=".">.</button>${E.lang ? '<button class="w" data-t="zeile">Zeile</button>' : ''}<button class="w f" data-t="fertig">${E.ok || 'Fertig'}</button></div>`;
}
function feld() { const f = document.querySelector(E.sel); if (!f) return; f.classList.add('an'); f.classList.remove('leer'); f.innerHTML = esc(E.v.slice(0, E.c)) + '<i></i>' + esc(E.v.slice(E.c)) }
function taste(c) {
  if (c === 'zeile') c = '\n';
  if (c === 'gross') { gross = !gross; return tastatur() } if (c === 'zeichen') { zeichen = !zeichen; return tastatur() }
  if (c === 'fertig') { const o = E; E = null; $('kb').hidden = true; o.fertig(o.v); return draw() }
  if (E.direkt) { if (c === 'weg') { N.key('BKSP', true); setTimeout(() => N.key('BKSP', false), 50) } else if (c === '\n') { N.key('ENTER', true); setTimeout(() => N.key('ENTER', false), 50) } else N.letter(gross && !zeichen ? c.toUpperCase() : c); if (gross) { gross = false; tastatur() } return }
  if (c === 'weg') { if (E.c) { E.v = E.v.slice(0, E.c - 1) + E.v.slice(E.c); E.c-- } }
  else if (E.v.length < E.max) { const t = gross && !zeichen && c !== 'ß' ? c.toUpperCase() : c; E.v = E.v.slice(0, E.c) + t + E.v.slice(E.c); E.c += t.length; const war = gross; gross = /[.!?\n] ?$/.test(E.v.slice(0, E.c)) && c !== '.'; if (war !== gross) tastatur() }
  if (E.tipp) E.tipp(E.v); feld();
}

// ---------- Ordner wählen
const rel = () => pk.exe.slice(pk.dirs[pk.i].length + 1);
function look() { pk.info = null; N.look(pk.dirs[pk.i]) }
function looked(o) { if (view === 'pruefen' && pk && o.path === pk.dirs[pk.i]) { pk.info = o; draw() } }
function copying(d, t, f) { const p = Math.floor(d / t * 100); cp = { p, f, t: zahl((d / 1073741824).toFixed(1)) + ' von ' + zahl((t / 1073741824).toFixed(1)) + ' GB' }; if (view === 'pruefen') draw() }
function added(o) {
  if (!pk) return; const neu = cp; cp = null; if (!o) { pk.busy = 0; if (role !== 'oben') draw(); return }
  const x = g(), m = o.app.match(/^STEAM_(\d+)$/); Object.assign(x, { t: 'exe', path: o.path, exe: rel(), proj: o.proj, drm: pk.info && pk.info.drm ? 1 : 0, gid: m ? +m[1] : 0 });
  pk = null; view = 'tab'; tab = 'spiel'; toast(neu ? 'Fertig kopiert und eingerichtet.' : 'Eingerichtet.'); save();
}
function mapTaken(id, ok) { const x = st.games.find(q => q.id === id); if (role === 'oben') return; if (!ok || !x) return toast('Das Bild konnte nicht geladen werden.'); x.map = Date.now(); x.pins = []; x.z = 100; view = 'tab'; tab = 'karte'; save() }
function backedUp(n) { if (role !== 'oben') { toast('Gesichert: ' + n); draw() } }
function restored() { if (role !== 'oben') toast('Spielstand zurückgeholt. Der bisherige ist mitgesichert.') }

// ---------- Aktionen
const bid = () => B[g().cur][0];
function zoom(f) { const x = g(), b = $('mapbox'), o = x.z; x.z = Math.max(100, Math.min(800, Math.round(o * f))); const k = x.z / o, l = (b.scrollLeft + b.clientWidth / 2) * k - b.clientWidth / 2, t = (b.scrollTop + b.clientHeight / 2) * k - b.clientHeight / 2; $('mapin').style.width = x.z + '%'; b.scrollTo(l, t); save(false) }
const keep = f => { const b = $('mapbox'), p = [b.scrollLeft, b.scrollTop]; f(); save(); $('mapbox').scrollTo(...p) };
function back() {
  if (!$('dark').hidden) { $('dark').hidden = true; return } if (E) return taste('fertig'); sure = '';
  const hoch = (p, a) => J(N.list('', a), {}).dirs.includes(p) ? '' : p.slice(0, p.lastIndexOf('/'));
  if (cp) return; if (view === 'ordner' && dir) dir = hoch(dir, false); else if (view === 'bilder' && bdir) bdir = hoch(bdir, true); else view = { ordner: 'art', steam: 'art', pruefen: 'ordner' }[view] || 'tab'; draw();
}
const A = {
  play, back, lib: () => N.library(), quit: () => { N.quit(); setTimeout(tick, 600) }, art: () => { konto(); view = 'art'; draw() }, spiele: () => { view = 'spiele'; draw() }, opt: () => { view = 'opt'; sure = ''; draw() },
  tab: i => { tab = i; view = 'tab'; sure = ''; draw() }, naechst: () => { st.sel = st.games[(st.games.indexOf(g()) + 1) % st.games.length].id; save() },
  pause: () => { N.pause(true); setTimeout(tick, 250) }, weiter: () => { N.pause(false); setTimeout(tick, 250) },
  ende: () => { if (sure !== 'ende') { sure = 'ende'; return draw() } sure = ''; N.quit(); toast('Das Spiel wird beendet …'); draw() },
  mess: () => { mess = { bis: Date.now() + 30000 }; N.measureStart(); draw() }, runweg: i => { g().runs.splice(i, 1); save() },
  art1: i => { Object.assign(g(), ART[i][2]); save() }, mehr: () => { mehr = true; draw() }, set: i => { const [k, v] = i.split('|'); g()[k] = k === 'res' ? v : +v; save() },
  wahl: i => { st.sel = st.games[i].id; view = 'tab'; tab = 'spiel'; save() }, neu: () => { const x = NEU('Neues Spiel'); st.games.push(x); st.sel = x.id; konto(); view = 'art'; save() },
  kexe: () => { dir = ''; view = 'ordner'; draw() }, ksteam: () => { konto(); view = 'steam'; draw() }, ask: () => N.askRead(),
  dir: i => { dir = fl.dirs[i]; draw(); $('m').scrollTop = 0 }, bdir: i => { bdir = fl.dirs[i]; draw(); $('m').scrollTop = 0 }, bilder: () => { view = 'bilder'; draw() }, bild: i => N.takeMap(g().id, fl.files[i]),
  exe: i => {
    const x = fl.files[i], d = []; let p = x.slice(0, x.lastIndexOf('/')); while (p && d.length < 7) { if (N.allowed(p)) d.push(p); p = p.slice(0, p.lastIndexOf('/')) }
    if (!d.length) return toast('Leg das Spiel zuerst in einen eigenen Ordner, zum Beispiel Download/Code Vein.');
    const b = d.findIndex(q => /\/binaries$/i.test(q)); pk = { exe: x, dirs: d, i: b < 0 ? 0 : Math.min(d.length - 1, b + 2) }; view = 'pruefen'; draw(); look();
  },
  root: i => { pk.i = +i; draw(); look() },
  nimm: i => { if (pk.busy) return; pk.busy = 1; const x = g(); if (x.n === 'Neues Spiel') x.n = pk.dirs[pk.i].split('/').pop(); if (+i) cp = { p: 0, f: '', t: 'wird gestartet' }; N.add(pk.dirs[pk.i], !!+i); draw() }, stopcopy: () => N.stopCopy(),
  snimm: i => { const s = acc.spiele[i]; let x = g(); if (fertig(x) || (x.guide && s.gid !== 678960)) { x = st.games.find(q => q.t === 'steam' && q.gid === s.gid) || NEU(s.n); if (!st.games.includes(x)) st.games.push(x); st.sel = x.id } Object.assign(x, { t: 'steam', gid: s.gid, n: x.guide ? x.n : s.n, proj: s.gid === 678960 ? 'CodeVein' : x.proj }); view = 'tab'; tab = 'spiel'; toast(s.n + ' ist eingerichtet.'); save() },
  neuziel: () => tippen({ sel: '[data-a=neuziel]', max: 120, ok: 'Dazu', fertig: v => { v = v.trim(); if (v) { g().goals.push({ t: v, d: 0 }); save(false) } } }), ziel: i => { const t = g().goals[i]; t.d = t.d ? 0 : 1; save() }, zielweg: i => { g().goals.splice(i, 1); save() },
  notiz: () => tippen({ sel: '#notiz', v: g().notes, max: 8000, lang: 1, tipp: v => { g().notes = v; save(false) }, fertig: v => { g().notes = v; save(false) } }),
  bnotiz: () => tippen({ sel: '[data-a=bnotiz]', v: g().bn[bid()] || '', lang: 1, fertig: v => { g().bn[bid()] = v.trim(); save(false) } }),
  name: () => tippen({ sel: 'header h1', v: g().n, max: 40, fertig: v => { g().n = v.trim() || g().n; save(false) } }), tippen: () => tippen({ sel: '#nichts', direkt: 1, lang: 1, fertig: () => { } }),
  zi: () => zoom(1.4), zo: () => zoom(1 / 1.4), pin: () => { keep(() => pin = !pin); if (pin) toast('Tippe auf die Karte. Tippe eine Markierung an, um sie zu löschen.') }, pinweg: i => { if (pin) keep(() => g().pins.splice(i, 1)) },
  bp: () => { g().cur = (g().cur + B.length - 1) % B.length; ph = 0; save() }, bn: () => { g().cur = (g().cur + 1) % B.length; ph = 0; save() }, ph: i => { ph = +i; draw() },
  tp: () => { const t = g().tries; t[bid()] = (t[bid()] || 0) + 1; save() }, tm: () => { const t = g().tries; t[bid()] = Math.max(0, (t[bid()] || 0) - 1); save() }, bd: () => { const d = g().done; d[bid()] = !d[bid()]; save() },
  sichern: () => N.backup(JSON.stringify(g())), holen: i => { if (sure !== i) { sure = i; return draw() } sure = ''; N.restore(JSON.stringify(g()), i); draw() },
  weg: () => { if (sure !== 'weg') { sure = 'weg'; return draw() } sure = ''; const x = g(); N.dropMap(x.id); st.games = st.games.filter(q => q !== x); if (!st.games.length) st.games = [JSON.parse(JSON.stringify(CV))]; st.sel = st.games[0].id; view = 'tab'; tab = 'spiel'; save() },
  dim: () => $('dark').hidden = false, swap: () => N.swap()
};
document.addEventListener('click', e => {
  const t = e.target.closest('[data-t]'); if (t && E) return taste(t.dataset.t);
  const b = e.target.closest('[data-a]');
  if (E && !E.direkt) {  // Tipp in den Text setzt die Schreibmarke
    const f = document.querySelector('.feld.an'), r = f && f.contains(e.target) && document.caretRangeFromPoint(e.clientX, e.clientY);
    if (f && f.contains(e.target)) { if (r && r.startContainer.nodeType === 3) { E.c = r.startOffset + (r.startContainer.previousSibling ? f.firstChild.nodeType === 3 && f.firstChild !== r.startContainer ? f.firstChild.length : 0 : 0); feld() } return }
  }
  if (b) { if (sure && !['ende', 'weg', 'holen'].includes(b.dataset.a)) sure = ''; return A[b.dataset.a](b.dataset.i) }
  if (pin && e.target.closest('#mapin')) { const r = $('mapin').getBoundingClientRect(); keep(() => g().pins.push([+((e.clientX - r.left) / r.width * 100).toFixed(2), +((e.clientY - r.top) / r.height * 100).toFixed(2)])) }
});
$('toast').onclick = () => $('toast').hidden = true;
$('dark').onclick = e => { e.stopPropagation(); $('dark').hidden = true };
// Maus und gehaltene Tasten
let mp = null; const kdown = new Map();
document.addEventListener('pointerdown', e => {
  const k = e.target.closest('[data-k]'); if (k) { const n = k.dataset.k; k.classList.add('an'); kdown.set(e.pointerId, k); k.setPointerCapture(e.pointerId); return n === 'L' || n === 'R' ? N.click(n === 'R', true) : N.key(n, true) }
  if (e.target.closest('#pad')) { mp = { x: e.clientX, y: e.clientY, t: Date.now(), w: 0, rx: 0, ry: 0 }; e.target.setPointerCapture(e.pointerId) }
});
document.addEventListener('pointermove', e => { if (!mp || kdown.has(e.pointerId)) return; const dx = (e.clientX - mp.x) * 1.8 + mp.rx, dy = (e.clientY - mp.y) * 1.8 + mp.ry, x = Math.round(dx), y = Math.round(dy); mp.rx = dx - x; mp.ry = dy - y; mp.x = e.clientX; mp.y = e.clientY; mp.w += Math.abs(x) + Math.abs(y); if (x || y) N.mouse(x, y) });
for (const t of ['pointerup', 'pointercancel']) document.addEventListener(t, e => {
  const k = kdown.get(e.pointerId); if (k) { kdown.delete(e.pointerId); k.classList.remove('an'); const n = k.dataset.k; return n === 'L' || n === 'R' ? N.click(n === 'R', false) : N.key(n, false) }
  if (mp && e.target.closest && e.target.closest('#pad')) { if (t === 'pointerup' && mp.w < 10 && Date.now() - mp.t < 300) { N.click(false, true); setTimeout(() => N.click(false, false), 60) } mp = null }
});

// ---------- Leben der Seite
let uhr = 0;
function takt() { clearTimeout(uhr); tick(); uhr = setTimeout(takt, S.phase === 'spiel' && role !== 'oben' ? 1000 : 2000) }
function shown() { laden(); konto(); draw(); takt() }
function gone() { clearTimeout(uhr) }
function setRole(r) { role = r; draw(); takt() }
laden(); konto(); draw(); takt(); window.ready = true;
