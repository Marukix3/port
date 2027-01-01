// Startseite (oben), Einrichtung und Einstellungen (unten). Während des Spiels übernimmt Below.java den unteren Bildschirm mit echten Ausschnitten
// aus dem Spiel, diese Seite ist dann nur noch „Mehr“. Die Gegenstelle „Native“ steht in Pane.java.
const N = window.Native, $ = i => document.getElementById(i), me = Math.random().toString(36).slice(2), HOST = 'https://intern.port/';
const esc = s => String(s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';'), zahl = x => String(x).replace('.', ','), P = JSON.stringify;
const J = (s, d) => { try { return JSON.parse(s) || d } catch (e) { return d } };

// breit: Bildbreite, hoch: zusätzliche Höhe für die Anzeigen unten (0 aus, 1 normal, 2 groß, 3 von selbst), cap: höchste Bildrate, tune und scale: nur Unreal-Spiele
const NEU = n => ({ id: 'g' + Date.now().toString(36), n, t: '', path: '', exe: '', gid: 0, proj: '', drm: 0, breit: 1280, hoch: 3, cap: 30, tune: 1, scale: 100, runs: [] });
// Code Vein hält seine Anzeigen im 16:9-Bild fest, deshalb dort keine zusätzliche Höhe
const CV = { ...NEU('Code Vein'), id: 'codevein', gid: 678960, hoch: 0, breit: 1920, scale: 70 };
// Unreal-Spiele zeichnen die 3D-Welt auf Wunsch gröber als Schrift und Anzeigen. Das spart Leistung, und die Ausschnitte unten bleiben scharf
const ART = {
  schoen: ['Schön', 'feines Bild, 30 FPS', { cap: 30, tune: 0 }, [1920, 85], 1600], mitte: ['Ausgewogen', '30 FPS', { cap: 30, tune: 1 }, [1920, 70], 1280],
  flott: ['Flüssig', 'bis 60 FPS', { cap: 60, tune: 2 }, [1600, 55], 1280], spar: ['Sparsam', 'kühl, leise', { cap: 30, tune: 2 }, [1280, 70], 960]
};
const art = (k, x) => { const [, , o, u, b] = ART[k]; return { ...o, breit: x.proj ? u[0] : b, scale: x.proj ? u[1] : 100 } };

let st = { games: [CV], sel: 'codevein' }, S = { phase: 'leer' }, acc = {}, role = location.hash.slice(1) || 'allein';
let schreibt = false, view = 'start', sure = '', mehr = false, dir = '', fl = {}, fund = null, fremdes = '', absturz = '', takte = 0, pk = null, cp = null, mess = null, opad = 0, last = '', bild = {};
const g = () => st.games.find(x => x.id === st.sel) || st.games[0];
function laden() { const o = J(N.load()); if (o && Array.isArray(o.games) && o.games.length) { st = o; for (const x of st.games) for (const [k, v] of Object.entries(NEU(''))) if (!(k in x)) x[k] = v } }
function save(redraw = true) { N.save(P(st)); N.sync(me); if (redraw) draw() }
function sync(who) { if (who === me) return; laden(); draw() }
let tt; function toast(s) { const t = $(role === 'oben' ? 'otoast' : 'toast'); t.textContent = s; t.hidden = false; clearTimeout(tt); tt = setTimeout(() => t.hidden = true, 4500) }

const fertig = x => x.t === 'exe' || x.t === 'steam';
const laeuft = () => S.phase === 'spiel' || S.phase === 'pause';
const brauchtSteam = x => x.t === 'steam' ? !acc.konto : x.t === 'exe' && x.drm && !acc.konto;
const label = x => !fertig(x) ? 'Noch nicht eingerichtet' : x.t === 'steam' ? 'Steam' : x.exe.split('/').pop();
const kurz = x => x.breit * 9 / 16 + 'p' + (x.proj ? ', Grafik ' + ['original', 'sparsam', 'minimal'][x.tune] + (x.scale < 100 ? ', 3D ' + x.scale + ' %' : '') : '');
function play() {
  const x = g(); if (!fertig(x)) { view = 'art'; return draw() }
  if (x.t === 'steam' && !acc.konto) return toast('Melde dich zuerst bei Steam an.');
  S.phase = 'start'; N.play(P(x)); draw(); setTimeout(tick, 400);
}

// ---------- Zustand
function tick() {
  const alt = S.phase, zwei = S.zwei; S = J(N.status(), S); const d = new Date();
  if (role === 'oben') $('ostat').textContent = `${d.getHours()}:${String(d.getMinutes()).padStart(2, '0')}   ${S.bat} %${S.laedt ? ', lädt' : ''}`;
  if (alt !== S.phase || zwei !== S.zwei) { if (alt === 'laufzeit' || S.phase === 'leer') { konto(); uebernimm() } if (S.phase === 'laufzeit') view = 'start'; if (laeuft() !== (alt === 'spiel' || alt === 'pause')) { view = laeuft() ? 'imspiel' : 'start' } draw() }
  else if (view === 'imspiel') werte();
  else if (S.phase === 'laufzeit' && role !== 'oben' && ++takte % 3 === 0) { const v = P(acc); konto(); if (P(acc) !== v) draw() }   // kommt ein Spiel dazu, steht es gleich da
  if (mess && S.phase !== 'spiel') mess = null;
  if (mess && Date.now() > mess.bis) { const r = J(N.measureEnd(), {}), x = g(); mess = null; if (r.fps > 0) { x.runs.unshift({ n: kurz(x), f: r.fps, l: r.low }); x.runs = x.runs.slice(0, 12); toast(`Im Schnitt ${zahl(r.fps)} FPS`); save() } else { toast('Keine Bilder gezählt. Versuch es im laufenden Spiel noch einmal.'); draw() } }
}
function werte() { const w = { fps: S.fps, cpu: S.cpu, gpu: S.gpu, chip: S.chip }; for (const [k, v] of Object.entries(w)) if ($(k)) $(k).textContent = v == null ? '–' : zahl(v) + { fps: '', cpu: ' %', gpu: ' %', chip: ' °C' }[k]; if ($('mrest') && mess) $('mrest').textContent = Math.max(0, Math.ceil((mess.bis - Date.now()) / 1000)) + ' s' }
const konto = () => acc = J(N.steam(), {});
/** Ist das gewählte Spiel inzwischen über Steam heruntergeladen, richtet es sich von selbst ein */
function uebernimm() { const x = g(), i = (acc.spiele || []).findIndex(s => x.gid && s.gid === x.gid); if (role !== 'oben' && !cp && !fertig(x) && i >= 0) { pk = null; A.snimm(i) } }

// ---------- Seiten unten
const V = {
  start() {
    const x = g(), p = S.phase;
    if (p === 'start' || p === 'boot') return `<div class="karte"><p><b>${esc(x.n)} wird gestartet</b></p><div class="balken lauf"><i></i></div><p>Beim ersten Mal lädt die App den Windows-Teil herunter und richtet ihn ein. Das dauert einige Minuten.</p></div><button data-a="quit">Abbrechen</button>`;
    if (p === 'laufzeit') {
      const da = x.gid && (acc.spiele || []).some(s => s.gid === x.gid), an = acc.konto ? '' : 'Melde dich oben bei Steam an. ';
      return `<div class="karte"><p>${da ? `<b>${esc(x.n)} ist heruntergeladen.</b> Tippe auf „Fertig“, dann kannst du es starten.` : fertig(x) ? (an || 'Oben ist deine Steam-Bibliothek offen. ') + 'Tippe danach hier auf „Fertig“.' : `${an}Such ${x.gid ? esc(x.n) : 'dein Spiel'} oben in der Bibliothek und lade es herunter. Sobald es da ist, steht es hier.`}</p></div><button class="go big" data-a="quit">Fertig, zurück zur Startseite</button>` + steamliste();
    }
    const ab = absturz ? `<div class="karte"><p><b>Die App wurde beim letzten Mal unerwartet beendet.</b></p><p>Grund laut Android: ${esc(absturz)}</p><p>Ein Bericht hilft, den Fehler zu finden.</p><div class="row"><button data-a="bericht" ${schreibt ? 'disabled' : ''}>${schreibt ? 'Bericht wird geschrieben …' : 'Bericht speichern'}</button><button data-a="abweg">Ausblenden</button></div></div>` : '';
    if (!fertig(x)) return ab + `<p>Lade das Spiel hier über Steam, oder nimm einen Spielordner, der schon auf dem Gerät liegt.</p><button class="go big" data-a="art">${esc(x.n)} einrichten</button>`;
    return ab + (brauchtSteam(x) ? `<div class="karte"><p>Dieses Spiel gehört zu Steam. Melde dich einmal mit deinem Konto an, sonst startet es wegen des Kopierschutzes wahrscheinlich nicht.</p><button data-a="lib">Bei Steam anmelden</button></div>` : '') +
      `<button class="go big" data-a="play">Starten</button><h2>Leistung</h2><div class="seg">${Object.entries(ART).map(([k, v]) => `<button data-a="art1" data-i="${k}" aria-pressed="${Object.entries(art(k, x)).every(([a, b]) => x[a] === b)}">${v[0]}<small>${v[1]}</small></button>`).join('')}</div>` +
      (mehr ? einzeln(x) : '<button data-a="mehr">Einzeln einstellen</button>') + liste(x) + (x.proj ? staende(x) : '') +
      `<h2>Spiel</h2><div class="row"><button data-a="art">Neu einrichten</button><button data-a="lib">${acc.konto ? 'Steam-Bibliothek' : 'Bei Steam anmelden'}</button><button data-a="opt">Optionen</button></div>`;
  },
  imspiel() {
    const x = g(); if (S.phase === 'pause') return `<p>Das Spiel ist angehalten.</p><button class="go big" data-a="weiter">Weiterspielen</button><p></p><button data-a="ende">${sure === 'ende' ? 'Wirklich beenden?' : 'Spiel beenden'}</button>`;
    return `<div class="werte"><div><small>FPS</small><b id="fps"></b></div><div><small>Prozessor</small><b id="cpu"></b></div><div><small>Grafik</small><b id="gpu"></b></div><div><small>Chip</small><b id="chip"></b></div></div>
      <div class="row"><button data-a="pause" style="flex:1">Anhalten</button><button data-a="mess" style="flex:1" ${mess ? 'disabled' : ''}>${mess ? 'Misst noch <span id="mrest"></span>' : '30 s messen'}</button><button data-a="ende" style="flex:1">${sure === 'ende' ? 'Wirklich?' : 'Beenden'}</button></div>
      <h2>Unterer Bildschirm</h2><div class="row"><button data-a="split" data-i="4">Ausschnitte anpassen</button><button data-a="still" aria-pressed="${!!S.still}">Oben einfrieren, wenn unten ein Menü offen ist</button></div>
      <p><small>Menü und Karte lassen sich mit zwei Fingern vergrößern und schieben.</small></p>
      <h2>Bericht</h2><button data-a="bericht" ${schreibt ? 'disabled' : ''}>${schreibt ? 'Bericht wird geschrieben …' : 'Bericht speichern'}</button>
      <p><small>Der Bericht hilft, die App genauer auf dein Spiel einzustellen. Spiele kurz, tippe dann hier. Er enthält technische Angaben und ein Bild des Spiels, keine Konten und keine Spieldateien. Er liegt danach unter Dokumente/Port-Bericht.zip.</small></p>
      <h2>Tastatur und Maus</h2><div class="row"><button data-a="tasten">Tasten und Maus</button><button data-a="tippen">Text tippen</button><button data-a="waffe">Waffe wechseln</button></div>${liste(x)}`;
  },
  tasten() { return `<div id="pad">Maus: hier wischen<br>Antippen klickt</div><div class="tk"><button data-k="L" style="grid-column:span 3">Linke Maustaste</button><button data-k="R" style="grid-column:span 3">Rechte Maustaste</button>
    ${[['ESC', 'Esc'], ['TAB', 'Tab'], ['ENTER', 'Enter'], ['SPACE', 'Leer'], ['SHIFT_L', 'Shift'], ['CTRL_L', 'Strg'], ['LEFT', '←'], ['UP', '↑'], ['DOWN', '↓'], ['RIGHT', '→'], ['F4', 'F4'], ['F11', 'F11']].map(k => `<button data-k="${k[0]}">${k[1]}</button>`).join('')}</div>` },
  // Einrichten
  art() { return `<button class="li exe" data-a="ksteam"><b>Spiel aus Steam</b>Am einfachsten: ${acc.konto ? '' : 'anmelden und '}direkt auf dem Gerät herunterladen.</button><button class="li" data-a="kexe"><b>Spielordner mit EXE</b>Der Ordner liegt auf dem Gerät, der SD-Karte oder einem USB-Stick.</button>
    <p><small>Hast du das Spiel in einer anderen App wie GameHub geladen? An deren Dateien lässt Android keine andere App. Lade es dann hier über Steam.</small></p><p><small>Vom PC kannst du den ganzen Spielordner kopieren. Melde dich dann zusätzlich bei Steam an.</small></p>` },
  ordner() {
    const ganz = '<button class="li" data-a="android" data-i="1"><b>Ganzen Ordner auswählen</b>Mit der Android-Auswahl, auch vom USB-Stick.</button>';
    if (!N.canRead()) return '<p>Damit die App deinen Spielordner findet und starten kann, braucht sie Zugriff auf alle Dateien. Die Einstellung öffnet sich auf dem anderen Bildschirm.</p><button class="go" data-a="ask">Zugriff erlauben</button><h2>Oder ohne diesen Zugriff</h2>' + ganz;
    fl = J(N.list(dir), {}); const l = ordnerliste();
    if (!dir) return '<button class="li exe" data-a="android" data-i="0"><b>Android-Dateiauswahl</b>Öffnet die normalen Dateien von Android. Tippe dort die EXE an.</button>' + ganz + `<h2>Oder hier suchen</h2>${l}<button data-a="pfad">Pfad eintippen</button>`;
    return `<p class="pfad"><small>${esc(dir)}</small></p>` + (l || '<p>Hier liegen keine Ordner und keine EXE-Dateien.</p>') + (fl.zip && !(fl.files || []).length ? `<p>Steckt dein Spiel noch in ${esc(fl.zip)}? Entpacke es zuerst in der Dateien-App.</p>` : '') +
      (fl.more ? `<p><small>Andere Dateien in diesem Ordner: ${fl.more}</small></p>` : '');
  },
  exen() { return fund.exen.map((f, i) => `<button class="li exe" data-a="exe2" data-i="${i}"><b>${esc(f.split('/').pop())}</b>${esc(f.includes('/') ? f.slice(0, f.lastIndexOf('/')) : 'Ganz vorn im Ordner')}</button>`).join('') },
  pruefen() {
    if (cp) return `<h2>Wird in die App kopiert</h2><div class="balken"><i style="width:${cp.p}%"></i></div><p>${cp.p} %, ${cp.t}</p><p><small>${esc(cp.f)}</small></p><p>Lass die App so lange offen.</p><button data-a="stopcopy">Abbrechen</button>`;
    const i = pk.info, q = n => zahl((n / 1073741824).toFixed(1)) + ' GB', eng = i && i.free < i.size + 1073741824;
    return (pk.baum ? '' : '<p>Wähle den obersten Ordner, der nur dieses Spiel enthält:</p>') + pk.dirs.map((d, k) => `<button class="ck ${k === pk.i ? 'on' : ''}" data-a="root" data-i="${k}"><span><b>${esc(d.split('/').pop())}</b><small>${pk.baum ? 'Aus der Android-Auswahl' : esc(d)}</small></span></button>`).join('') +
      `<p>Gestartet wird ${esc(rel())}</p>` + (!i ? '<p>Ordner wird angesehen …</p>' : `<p>Größe ${q(i.size)}, in der App frei ${q(i.free)}</p>` + (i.drm && !acc.konto ? '<p>Das Spiel benutzt Steam. Nach dem Einrichten solltest du dich einmal anmelden.</p>' : '') +
      `<button class="go big" data-a="nimm" data-i="1" ${eng ? 'disabled' : ''}>In die App kopieren</button><p><small>Empfohlen: lädt am schnellsten und läuft am stabilsten. ${eng ? 'Dafür ist gerade zu wenig Platz frei.' : 'Den alten Ordner kannst du danach selbst löschen.'}</small></p>` + (pk.baum ? '' : '<button data-a="nimm" data-i="0">Ordner dort lassen</button><p><small>Spart Platz, kann aber länger laden.</small></p>'));
  },
  steam() { return `<div class="karte"><p>${acc.konto ? 'Lade das Spiel in der Bibliothek herunter. Danach erscheint es hier.' : 'Melde dich auf dem anderen Bildschirm bei Steam an und lade dein Spiel dort herunter. Danach erscheint es hier.'}</p><button class="go" data-a="lib">${acc.konto ? 'Steam-Bibliothek öffnen' : 'Bei Steam anmelden'}</button></div>` + steamliste() },
  spiele() { return st.games.map((x, i) => `<button class="li" data-a="wahl" data-i="${i}"><b>${esc(x.n)}</b>${esc(label(x))}</button>`).join('') + '<button data-a="neu" style="width:100%">Spiel hinzufügen</button>' },
  opt() { const x = g(); return `<div class="row">${S.zwei ? '<button data-a="swap">Bildschirme tauschen</button>' : ''}<button data-a="bericht" ${schreibt ? 'disabled' : ''}>Bericht speichern</button><button data-a="name">Umbenennen</button><button data-a="weg">${sure === 'weg' ? 'Eintrag wirklich entfernen?' : 'Aus der Liste entfernen'}</button></div><p><small>Die Spieldateien bleiben beim Entfernen liegen.</small></p>
    <h2>Über die App</h2><p><small>Inoffizielles Fanprojekt, nicht von Bandai Namco, Valve oder GameNative. Der Windows-Teil ist GameNative 1.4.3 (GPL-3.0), leicht angepasst: ohne Werbung, Update-Hinweis und Nutzungsstatistik. Quellcode: github.com/Marukix3/port</small></p>` }
};
const TITEL = { art: 'Woher kommt das Spiel?', ordner: 'Wo liegt das Spiel?', exen: 'Welche EXE startet das Spiel?', pruefen: 'Spielordner', steam: 'Spiel aus Steam', spiele: 'Deine Spiele', opt: 'Optionen', tasten: 'Tasten und Maus' };
const ordnerliste = () => (fl.files || []).map((f, i) => `<button class="li exe" data-a="exe" data-i="${i}"><b>${esc(f.split('/').pop())}</b>Diese EXE starten</button>`).join('') + (fl.dirs || []).map((f, i) => `<button class="li" data-a="dir" data-i="${i}">${dir ? esc(f.split('/').pop()) : i ? 'SD-Karte' : 'Interner Speicher'}</button>`).join('');
const steamliste = () => (acc.spiele || []).length ? '<h2>Heruntergeladen</h2>' + acc.spiele.map((s, i) => `<button class="li exe" data-a="snimm" data-i="${i}"><b>${esc(s.n)}</b>Übernehmen</button>`).join('') : '';
const seg = (t, k, l) => `<p style="margin-bottom:2px">${t}</p><div class="seg">${l.map(([v, n]) => `<button data-a="set" data-i="${k}|${v}" aria-pressed="${g()[k] === v}">${n}</button>`).join('')}</div>`;
const einzeln = x => seg('Auflösung', 'breit', [[960, '540p'], [1280, '720p'], [1600, '900p'], [1920, '1080p']]) + seg('Höchste Bildrate', 'cap', [[30, '30'], [40, '40'], [60, '60'], [0, 'Frei']]) +
  seg('Höheres Bild, damit Anzeigen nur unten stehen', 'hoch', [[3, 'Automatisch'], [0, 'Aus'], [1, 'Normal'], [2, 'Groß']]) +
  (x.proj ? seg('Grafik im Spiel', 'tune', [[0, 'Original'], [1, 'Sparsam'], [2, 'Minimal']]) + seg('3D-Auflösung, Schrift bleibt scharf', 'scale', [[100, '100 %'], [85, '85 %'], [70, '70 %'], [55, '55 %']]) : '') + '<p><small>Gilt ab dem nächsten Start. Ruckelt es, senke zuerst die Grafik, dann die 3D-Auflösung.</small></p>';
const liste = x => x.runs.length ? '<h2>Gemessen</h2>' + x.runs.map((r, i) => `<div class="run"><span>${esc(r.n)}</span><b>${zahl(r.f)} FPS</b><button data-a="runweg" data-i="${i}" aria-label="Messung löschen">×</button></div>`).join('') : '';
function staende(x) { const l = J(N.backups(P(x)), []); return `<h2>Spielstände</h2><button data-a="sichern">Jetzt sichern</button>` + l.slice(0, 4).map(n => `<div class="zwei" style="margin-top:8px"><span style="align-self:center">${esc(n)}</span><button data-a="holen" data-i="${esc(n)}">${sure === n ? 'Wirklich?' : 'Zurückholen'}</button></div>`).join('') + (l.length ? '' : '<p><small>Sicherungen landen in Dokumente/Port-Spielstände.</small></p>') }

// ---------- Zeichnen
function draw() {
  $('oben').hidden = role !== 'oben'; $('unten').hidden = role === 'oben'; if (role === 'oben') return obenauf();
  if (fremdes) { $('head').innerHTML = '<h1>Schau auf den anderen Bildschirm</h1>'; $('m').innerHTML = `<p>${esc(fremdes)}</p><button data-a="zurueck">Zurück zur App</button>`; $('nav').innerHTML = last = ''; $('kb').hidden = true; return }
  if (!V[view] || (view === 'pruefen' && !pk) || (view === 'exen' && !fund)) view = 'start';
  const x = g(), key = view + x.id + S.phase, y = $('m').scrollTop, wurzel = view === 'start' || view === 'imspiel';
  $('head').innerHTML = (wurzel ? '' : '<button data-a="back" aria-label="Zurück">‹</button>') + `<h1>${esc(wurzel ? x.n : TITEL[view])}</h1>` + (view === 'start' && S.phase === 'leer' ? '<button data-a="spiele">Spiele</button>' : '');
  $('m').innerHTML = E ? `<div class="feld" id="feld"></div>` : V[view](); $('m').scrollTop = key === last ? y : 0; last = key; $('kb').hidden = !E;
  $('nav').innerHTML = S.phase === 'spiel' && !E ? [['Items', 0], ['Menü', 1], ['Karte', 2], ['Mehr', 3], x.gid === CV.gid ? ['Alle Items', 5] : ['', 3]].map(([n, i]) => `<button data-a="split" data-i="${i}" ${n === 'Mehr' ? 'aria-current="page"' : ''}>${n}</button>`).join('') : '';
  werte(); if (E) feld();
}
/** Oben steht das Artwork, das auch der Steam-Shop zeigt. Die App lädt es auf dem Gerät, mitgeliefert wird es nicht. */
function artwork(x) {
  const b = x.gid && bild[x.gid]; if (x.gid && b === undefined) { bild[x.gid] = 0; N.art(x.gid) }
  $('oben').style.backgroundImage = b ? `linear-gradient(90deg,#000c,#0000 70%),url(${HOST}art/${x.gid}/hero)` : '';
  if (b > 1) $('logo').src = `${HOST}art/${x.gid}/logo`; $('logo').hidden = !(b > 1); $('oname').hidden = b > 1;
}
function artReady(gid, n) { bild[gid] = n; if (role === 'oben') draw() }
function obenauf() {
  const x = g(), b = []; artwork(x); $('oname').textContent = x.n;
  $('otext').textContent = S.phase === 'start' ? 'Wird vorbereitet …' : !fertig(x) ? 'Richte das Spiel unten ein.' : brauchtSteam(x) ? 'Melde dich einmal bei Steam an, dann kann es losgehen.' : kurz(x) + (x.cap ? ', höchstens ' + x.cap + ' FPS' : '');
  if (S.phase !== 'start') { if (brauchtSteam(x)) b.push(['lib', 'Bei Steam anmelden']); if (fertig(x)) b.push(['play', 'Starten']); if (st.games.length > 1) b.push(['naechst', 'Anderes Spiel']) }
  if (opad >= b.length) opad = 0;
  $('oknopf').innerHTML = b.map((k, i) => `<button data-a="${k[0]}" class="${i === opad ? 'wahl' : ''}">${k[1]}</button>`).join('');
}
/** Controller auf der Startseite */
function pad(k) {
  if (role === 'unten') return; if (role === 'allein') { if (k === 'ok' && view === 'start' && S.phase === 'leer') play(); return }
  const b = $('oknopf').children; if (!b.length) return;
  if (k === 'ok') b[opad].click(); else { opad = (opad + (k === 'links' || k === 'hoch' ? b.length - 1 : 1)) % b.length; obenauf() }
}

// ---------- Eigene Tastatur: Der untere Bildschirm nimmt dem Spiel nie den Tastenfokus weg, deshalb gibt es hier keine Android-Tastatur
let E = null, gross = true, zeichen = false;
const REIHEN = [['1234567890', 'qwertzuiopü', 'asdfghjklöä', 'yxcvbnmß'], ['1234567890', '!?.,:;-()/', '"\'+=%&#*@€', '_<>[]°§~|']];
function tippen(o) { $('toast').hidden = true; E = { v: '', max: 200, ...o }; gross = !E.v; zeichen = false; draw(); tastatur() }
function tastatur() {
  const r = REIHEN[+zeichen], k = c => `<button data-t="${esc(c)}">${esc(gross && !zeichen && c !== 'ß' ? c.toUpperCase() : c)}</button>`;
  $('kb').innerHTML = r.map((z, i) => '<div>' + (i === 3 ? `<button class="w" data-t="gross">${gross ? '⇩' : '⇧'}</button>` : '') + [...z].map(k).join('') + (i === 3 ? '<button class="w" data-t="weg">⌫</button>' : '') + '</div>').join('') +
    `<div><button class="w" data-t="zeichen">${zeichen ? 'abc' : '!?&'}</button><button data-t=",">,</button><button class="l" data-t=" ">Leer</button><button data-t=".">.</button><button class="w" data-t="zeile">${E.direkt ? 'Enter' : ''}</button><button class="w f" data-t="fertig">Fertig</button></div>`;
}
const feld = () => $('feld').innerHTML = esc(E.v) + '<i></i>';
function taste(c) {
  if (c === 'gross') { gross = !gross; return tastatur() } if (c === 'zeichen') { zeichen = !zeichen; return tastatur() }
  if (c === 'fertig') { const o = E; E = null; $('kb').hidden = true; o.fertig(o.v); return draw() }
  const z = gross && !zeichen && c !== 'ß' ? c.toUpperCase() : c, tipp = k => { N.key(k, true); setTimeout(() => N.key(k, false), 60) };
  if (c === 'weg') { E.v = E.v.slice(0, -1); if (E.direkt) tipp('BKSP') } else if (c === 'zeile') { if (E.direkt) { tipp('ENTER'); E.v = '' } }
  else if (E.v.length < E.max) { E.v += z; if (E.direkt) N.letter(z); if (gross) { gross = false; tastatur() } }
  feld();
}

// ---------- Ordner wählen
const rel = () => pk.exe.slice(pk.dirs[pk.i].length + 1);
function look() { if (pk.baum) return; pk.info = null; N.look(pk.dirs[pk.i]) }
/** x: Pfad der EXE, wurzel: der Ordner, den man selbst ausgewählt hat */
function nimmExe(x, wurzel) {
  const d = []; let p = x.slice(0, x.lastIndexOf('/')); while (p && d.length < 7) { if (N.allowed(p)) d.push(p); p = p.slice(0, p.lastIndexOf('/')) }
  if (!d.length) return toast('Leg das Spiel zuerst in einen eigenen Ordner, zum Beispiel Download/Code Vein.');
  const b = d.findIndex(q => /\/binaries$/i.test(q)), w = d.indexOf(wurzel); pk = { exe: x, dirs: d, i: w >= 0 ? w : b < 0 ? 0 : Math.min(d.length - 1, b + 2) }; view = 'pruefen'; draw(); look();
}
function nimmFund(i) {
  const o = fund, f = o.exen[i]; if (o.pfad) return nimmExe(o.pfad + '/' + f, o.pfad);
  pk = { exe: o.name + '/' + f, dirs: [o.name], i: 0, baum: o.baum, info: { path: o.name, size: o.size, free: o.free, drm: o.drm } }; view = 'pruefen'; draw();
}
/** Auf dem anderen Bildschirm ist gerade ein Fenster von Android offen, h sagt, was dort zu tun ist */
function fremd(h) { if (role !== 'unten') return; fremdes = h; draw(); if (!h) abholen() }
/** Holt ab, was in Androids Dateiauswahl angetippt wurde */
function abholen() {
  if (role === 'oben') return; const o = J(N.picked(), null); if (!o) return;
  if (o.busy) return toast('Der Ordner wird angesehen …'); $('toast').hidden = true; if (o.say) return toast(o.say); if (o.exe) return nimmExe(o.exe);
  if (!o.exen || !o.exen.length) return toast('In diesem Ordner liegt keine EXE.'); fund = o; if (o.exen.length === 1) return nimmFund(0); view = 'exen'; draw();
}
function looked(o) { if (view === 'pruefen' && pk && o.path === pk.dirs[pk.i]) { pk.info = o; draw() } }
function copying(d, t, f) { const q = n => zahl((n / 1073741824).toFixed(1)); cp = { p: t ? Math.min(100, Math.floor(d / t * 100)) : 0, f, t: q(d) + ' von ' + q(t) + ' GB' }; if (view === 'pruefen') draw() }
function added(o) {
  if (!pk) return; const neu = cp; cp = null; if (!o) { pk.busy = 0; return draw() }
  const x = g(), m = o.app.match(/^STEAM_(\d+)$/), frisch = !x.t && x.breit === 1280 && x.scale === 100; Object.assign(x, { t: 'exe', path: o.path, exe: rel(), proj: o.proj, drm: pk.info && pk.info.drm ? 1 : 0, gid: m ? +m[1] : x.gid });
  if (frisch) Object.assign(x, art('mitte', x)); pk = null; view = 'start'; toast(neu ? 'Fertig kopiert und eingerichtet.' : 'Eingerichtet.'); save();
}
function backedUp(n) { if (role !== 'oben') { toast('Gesichert: ' + n); draw() } }
function reported(n) { schreibt = false; if (n) absturz = ''; if (role !== 'oben') { if (n) toast('Fertig: Dokumente/' + n); draw() } }
function restored() { if (role !== 'oben') toast('Spielstand zurückgeholt. Der bisherige ist mitgesichert.') }

// ---------- Aktionen
function back() {
  if (E) return taste('fertig'); sure = ''; if (cp) return;
  if (view === 'ordner' && dir) dir = J(N.list(''), {}).dirs.includes(dir) ? '' : dir.slice(0, dir.lastIndexOf('/')); else view = { ordner: 'art', steam: 'art', exen: 'ordner', pruefen: pk && fund && fund.exen.length > 1 && (pk.baum || pk.exe.startsWith(fund.pfad + '/')) ? 'exen' : 'ordner' }[view] || (laeuft() ? 'imspiel' : 'start'); draw();
}
const A = {
  play, back, lib: () => N.library(), quit: () => { N.quit(); setTimeout(tick, 600) }, art: () => { konto(); view = 'art'; draw() }, spiele: () => { view = 'spiele'; draw() }, opt: () => { view = 'opt'; sure = ''; draw() }, tasten: () => { view = 'tasten'; draw() },
  naechst: () => { st.sel = st.games[(st.games.indexOf(g()) + 1) % st.games.length].id; save() }, split: i => N.split(+i), waffe: () => N.press('waffe'), still: () => { N.still(!S.still); tick(); draw() },
  pause: () => { N.pause(true); setTimeout(tick, 250) }, weiter: () => { N.pause(false); setTimeout(tick, 250) },
  ende: () => { if (sure !== 'ende') { sure = 'ende'; return draw() } sure = ''; N.quit(); toast('Das Spiel wird beendet …'); draw() },
  mess: () => { mess = { bis: Date.now() + 30000 }; N.measureStart(); draw() }, runweg: i => { g().runs.splice(i, 1); save() },
  art1: i => { Object.assign(g(), art(i, g())); save() }, mehr: () => { mehr = true; draw() }, set: i => { const [k, v] = i.split('|'); g()[k] = +v; save() },
  wahl: i => { st.sel = st.games[i].id; view = 'start'; save() }, neu: () => { const x = NEU('Neues Spiel'); st.games.push(x); st.sel = x.id; konto(); view = 'art'; save() },
  kexe: () => { dir = ''; fund = null; view = 'ordner'; draw() }, android: i => { fund = null; N.pick(!!+i) }, zurueck: () => N.front(), abweg: () => { absturz = ''; draw() },
  pfad: () => tippen({ v: '/storage/emulated/0/', max: 300, fertig: v => { const o = J(N.find(v.trim().replace(/\/+$/, '')), {}); if (o.exe) nimmExe(o.exe); else if (o.dir) dir = o.dir; else setTimeout(() => toast('Unter diesem Pfad liegt kein Ordner und keine EXE.'), 50) } }), ksteam: () => { konto(); view = 'steam'; draw() }, ask: () => N.askRead(), dir: i => { dir = fl.dirs[i]; draw(); $('m').scrollTop = 0 },
  exe: i => { fund = null; nimmExe(fl.files[i]) }, exe2: i => nimmFund(+i),
  root: i => { pk.i = +i; draw(); look() },
  nimm: i => { if (pk.busy) return; pk.busy = 1; const x = g(); if (x.n === 'Neues Spiel') x.n = pk.dirs[pk.i].split('/').pop(); if (+i) cp = { p: 0, f: '', t: 'wird gestartet' }; if (pk.baum) N.addTree(pk.baum); else N.add(pk.dirs[pk.i], !!+i); draw() }, stopcopy: () => N.stopCopy(),
  snimm: i => { const s = acc.spiele[i]; let x = g(); if (fertig(x) || (x.gid && x.gid !== s.gid)) { x = st.games.find(q => q.gid === s.gid && !fertig(q)) || st.games.find(q => q.t === 'steam' && q.gid === s.gid) || NEU(s.n); if (!st.games.includes(x)) st.games.push(x); st.sel = x.id } Object.assign(x, { t: 'steam', gid: s.gid, n: x.id === 'codevein' ? x.n : s.n, proj: s.gid === 678960 ? 'CodeVein' : x.proj }); view = 'start'; toast(s.n + ' ist eingerichtet.'); save() },
  name: () => tippen({ v: g().n, max: 40, fertig: v => { g().n = v.trim() || g().n; save(false) } }), tippen: () => tippen({ direkt: 1, fertig: () => { } }),
  bericht: () => { schreibt = true; N.report(); draw() }, sichern: () => N.backup(P(g())), holen: i => { if (sure !== i) { sure = i; return draw() } sure = ''; N.restore(P(g()), i); draw() },
  weg: () => { if (sure !== 'weg') { sure = 'weg'; return draw() } sure = ''; const x = g(); st.games = st.games.filter(q => q !== x); if (!st.games.length) st.games = [{ ...CV, runs: [] }]; st.sel = st.games[0].id; view = 'start'; save() }, swap: () => N.swap()
};
document.addEventListener('click', e => {
  const t = e.target.closest('[data-t]'); if (t && E) return taste(t.dataset.t);
  const b = e.target.closest('[data-a]'); if (!b) return; if (sure && !['ende', 'weg', 'holen'].includes(b.dataset.a)) sure = ''; A[b.dataset.a](b.dataset.i);
});
$('toast').onclick = () => $('toast').hidden = true;
// Maus und gehaltene Tasten
let mp = null; const unten = new Map();
document.addEventListener('pointerdown', e => {
  const k = e.target.closest('[data-k]'); if (k) { const n = k.dataset.k; k.classList.add('an'); unten.set(e.pointerId, k); k.setPointerCapture(e.pointerId); return n === 'L' || n === 'R' ? N.click(n === 'R', true) : N.key(n, true) }
  if (e.target.closest('#pad')) { mp = { x: e.clientX, y: e.clientY, t: Date.now(), w: 0, rx: 0, ry: 0 }; e.target.setPointerCapture(e.pointerId) }
});
document.addEventListener('pointermove', e => { if (!mp || unten.has(e.pointerId)) return; const dx = (e.clientX - mp.x) * 1.8 + mp.rx, dy = (e.clientY - mp.y) * 1.8 + mp.ry, x = Math.round(dx), y = Math.round(dy); mp.rx = dx - x; mp.ry = dy - y; mp.x = e.clientX; mp.y = e.clientY; mp.w += Math.abs(x) + Math.abs(y); if (x || y) N.mouse(x, y) });
for (const t of ['pointerup', 'pointercancel']) document.addEventListener(t, e => {
  const k = unten.get(e.pointerId); if (k) { unten.delete(e.pointerId); k.classList.remove('an'); const n = k.dataset.k; return n === 'L' || n === 'R' ? N.click(n === 'R', false) : N.key(n, false) }
  if (mp && e.target.closest && e.target.closest('#pad')) { if (t === 'pointerup' && mp.w < 10 && Date.now() - mp.t < 300) { N.click(false, true); setTimeout(() => N.click(false, false), 60) } mp = null }
});

// ---------- Leben der Seite
let uhr = 0;
function takt() { clearTimeout(uhr); tick(); uhr = setTimeout(takt, S.phase === 'spiel' && role !== 'oben' ? 1000 : 2000) }
function shown() { for (const k in bild) if (!bild[k]) delete bild[k]; laden(); konto(); fremdes = ''; uebernimm(); draw(); takt(); abholen() }
function gone() { clearTimeout(uhr); $('toast').hidden = true }
function setRole(r) { role = r; draw(); takt() }
laden(); konto(); if (role !== 'oben') absturz = N.crash(); draw(); takt(); window.ready = true;
