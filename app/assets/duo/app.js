// Startseite (oben), Einrichtung und Einstellungen (unten). Während des Spiels übernimmt Below.java den unteren Bildschirm mit echten Ausschnitten
// aus dem Spiel, diese Seite ist dann nur noch „Mehr“. Die Gegenstelle „Native“ steht in Pane.java.
const N = window.Native, $ = i => document.getElementById(i), me = Math.random().toString(36).slice(2), HOST = 'https://intern.port/';
const esc = s => String(s).replace(/[&<>"']/g, c => '&#' + c.charCodeAt(0) + ';'), zahl = x => String(x).replace('.', ','), P = JSON.stringify;
const J = (s, d) => { try { return JSON.parse(s) || d } catch (e) { return d } };

// online: echtes Steam im Hintergrund, breit: Bildbreite, hoch: zusätzliche Höhe für die Anzeigen unten (0 aus, 1 normal, 2 groß, 3 von selbst), cap: höchste Bildrate, tune und scale: nur Unreal-Spiele
const NEU = n => ({ id: 'g' + Date.now().toString(36), n, t: '', path: '', exe: '', gid: 0, proj: '', drm: 0, online: 0, breit: 1280, hoch: 3, cap: 30, tune: 1, scale: 100, runs: [] });
// Code Vein hält seine Anzeigen im 16:9-Bild fest, deshalb dort keine zusätzliche Höhe
const VEIN = { hoch: 0, breit: 1920, scale: 70, online: 1 }, CV = { ...NEU('Code Vein'), id: 'codevein', gid: 678960, ...VEIN };
// Unreal-Spiele zeichnen die 3D-Welt auf Wunsch gröber als Schrift und Anzeigen. Das spart Leistung, und die Ausschnitte unten bleiben scharf
const ART = {
  schoen: ['Schön', 'feines Bild, 30 FPS', { cap: 30, tune: 0 }, [1920, 85], 1600], mitte: ['Ausgewogen', '30 FPS', { cap: 30, tune: 1 }, [1920, 70], 1280],
  flott: ['Flüssig', 'bis 60 FPS', { cap: 60, tune: 2 }, [1600, 55], 1280], spar: ['Sparsam', 'kühl, leise', { cap: 30, tune: 2 }, [1280, 70], 960]
};
const art = (k, x) => { const [, , o, u, b] = ART[k]; return { ...o, breit: x.proj ? u[0] : b, scale: x.proj ? u[1] : 100 } };

let st = { games: [{ ...CV, runs: [] }], sel: 'codevein', v: 6 }, S = { phase: 'leer' }, acc = {}, role = location.hash.slice(1) || 'allein';
// apps: andere Apps mit Spielen, liste: gefundene Spiele, fund: das gewählte Spiel, cp: Kopie läuft
let schreibt = false, view = 'start', sure = '', mehr = false, apps = [], liste = [], fund = null, cp = null, fremdes = '', absturz = null, takte = 0, mess = null, opad = 0, last = '', qrAlt = '', bild = {};
const g = () => st.games.find(x => x.id === st.sel) || st.games[0];
function laden() { const o = J(N.load()); if (o && Array.isArray(o.games) && o.games.length) { st = o; for (const x of st.games) { for (const [k, v] of Object.entries(NEU(''))) if (!(k in x)) x[k] = v; if (!st.v && x.gid === CV.gid && x.breit === 1280 && x.hoch === 3 && x.scale === 100) Object.assign(x, VEIN); if (!(st.v > 5) && x.gid === CV.gid) x.online = 1 } st.v = 6 } }   // bis 1.4 bekam Code Vein aus der Steam-Liste die Werte für andere Spiele, bis 1.5 lief es ohne das echte Steam
function save(redraw = true) { N.save(P(st)); N.sync(me); if (redraw) draw() }
function sync(who) { if (who === me) return; laden(); draw() }
let tt; function toast(s) { const t = $(role === 'oben' ? 'otoast' : 'toast'); t.textContent = s; t.hidden = false; clearTimeout(tt); tt = setTimeout(() => t.hidden = true, Math.max(4500, s.length * 75)) }

const fertig = x => x.t === 'exe' || x.t === 'steam';
const laeuft = () => S.phase === 'spiel' || S.phase === 'pause';
const brauchtSteam = x => x.t === 'steam' ? !acc.konto : x.t === 'exe' && x.drm && !acc.konto;
/** Code Vein kann ohne Steam-Konto nicht starten, dafür sorgt sein Kopierschutz. Andere Spiele mit Steam-Anschluss schaffen es manchmal */
const ohneSteam = x => x.t === 'exe' && !(x.gid === CV.gid && x.drm);
const startet = () => S.phase === 'start' || S.phase === 'boot' || S.phase === 'laden';
const label = x => !fertig(x) ? 'Noch nicht eingerichtet' : x.t === 'steam' ? 'Steam' : x.exe.split('/').pop();
const kurz = x => x.breit * 9 / 16 + 'p' + (x.proj ? ', Grafik ' + ['original', 'sparsam', 'minimal'][x.tune] + (x.scale < 100 ? ', 3D ' + x.scale + ' %' : '') : '');
const play = () => los(false);
/** Startet das Spiel. Fehlt ihm das Steam-Konto, zeigt die App zuerst den QR-Code und startet danach von selbst */
function los(mit) {
  const x = g(); if (!fertig(x)) return draw();
  const an = brauchtSteam(x) && (mit || !ohneSteam(x));
  absturz = null; S.phase = an ? 'anmelden' : 'start'; S.start = S.qr = null; N.play(P({ ...x, konto: an ? 2 : +!!acc.konto })); draw(); setTimeout(tick, 400);
}

// ---------- Zustand
function tick() {
  const alt = S.phase, zwei = S.zwei; S = J(N.status(), S); const d = new Date();
  if (role === 'oben') $('ostat').textContent = `${d.getHours()}:${String(d.getMinutes()).padStart(2, '0')}   ${S.bat} %${S.laedt ? ', lädt' : ''}`;
  if (alt !== S.phase || zwei !== S.zwei) { if (alt === 'laufzeit' || alt === 'anmelden' || S.phase === 'leer') { konto(); uebernimm() } if (S.phase === 'laufzeit') view = 'start'; if (laeuft() !== (alt === 'spiel' || alt === 'pause')) { view = laeuft() ? 'imspiel' : 'start' } draw() }
  else if (view === 'imspiel') werte();
  else if (startet()) role === 'oben' ? obenauf() : stand();
  else if (S.phase === 'anmelden') { const v = P(S.qr || {}); if (v !== qrAlt) { qrAlt = v; draw() } }
  else if (S.phase === 'laufzeit' && role !== 'oben' && ++takte % 3 === 0) { const v = P(acc); konto(); if (P(acc) !== v) draw() }   // kommt ein Spiel dazu, steht es gleich da
  if (mess && S.phase !== 'spiel') mess = null;
  if (mess && Date.now() > mess.bis) { const r = J(N.measureEnd(), {}), x = g(); mess = null; if (r.fps > 0) { x.runs.unshift({ n: kurz(x), f: r.fps, l: r.low }); x.runs = x.runs.slice(0, 12); toast(`Im Schnitt ${zahl(r.fps)} FPS`); save() } else { toast('Keine Bilder gezählt. Versuch es im laufenden Spiel noch einmal.'); draw() } }
}
function werte() { const w = { fps: S.fps, cpu: S.cpu, gpu: S.gpu, chip: S.chip }; for (const [k, v] of Object.entries(w)) if ($(k)) $(k).textContent = v == null ? '–' : zahl(v) + { fps: '', cpu: ' %', gpu: ' %', chip: ' °C' }[k]; if ($('mrest') && mess) $('mrest').textContent = Math.max(0, Math.ceil((mess.bis - Date.now()) / 1000)) + ' s' }
const konto = () => acc = J(N.steam(), {});
/** Ist das gewählte Spiel inzwischen über Steam heruntergeladen, richtet es sich von selbst ein */
function uebernimm() { const x = g(), i = (acc.spiele || []).findIndex(s => x.gid && s.gid === x.gid); if (role !== 'oben' && !cp && !fertig(x) && i >= 0) A.snimm(i) }

/** Was bei der Anmeldung gerade zu tun ist */
const anmelden = () => { const q = S.qr || {}; return q.fehler || (q.code ? 'Scanne den Code mit der Steam-App auf deinem Handy.' : q.t || 'Die App verbindet sich mit Steam.') };
/** Der QR-Code von Steam. Die Punkte kommen aus der App, eine Zeile je Reihe */
function qr() {
  const r = S.qr && S.qr.code ? S.qr.code.split('\n') : [], n = r.length + 6;
  return r.length ? `<svg viewBox="-3 -3 ${n} ${n}" shape-rendering="crispEdges" role="img" aria-label="QR-Code für die Steam-App"><path d="${r.map((l, y) => [...l.matchAll(/1+/g)].map(m => `M${m.index} ${y}h${m[0].length}v1h-${m[0].length}z`).join('')).join('')}"/></svg>` : '';
}

// ---------- Seiten unten
const V = {
  start() {
    const x = g(), p = S.phase;
    if (startet()) { const [a, b, c] = lage(); return `<div class="karte"><p><b>${esc(x.n)} wird gestartet</b></p><div class="balken lauf"><i></i></div><p id="lage">${a}</p><p><small id="lage2">${b}</small></p></div><div class="row" id="lage3">${c}</div>`; }
    if (p === 'anmelden') {
      const q = S.qr || {}, c = qr();
      return `<div class="karte"><p><b>${esc(anmelden())}</b></p>${c || q.fehler ? '' : '<div class="balken lauf"><i></i></div>'}${c && role === 'allein' ? `<div class="qr">${c}</div>` : ''}${c ? '<p>Öffne dort unten das Schild „Steam Guard“, tippe auf „QR-Code scannen“ und bestätige die Anmeldung. Danach startet das Spiel von selbst.</p>' : ''}
        <p><small>Das ist nur beim ersten Mal nötig. ${x.gid === CV.gid ? 'Code Vein hat einen Kopierschutz und fragt' : 'Das Spiel fragt'} bei Steam nach, ob es dir gehört.</small></p></div><div class="row"><button data-a="quit">Abbrechen</button><button data-a="passwort">Mit Name und Passwort anmelden</button></div>`;
    }
    if (p === 'laufzeit') {
      const da = x.gid && (acc.spiele || []).some(s => s.gid === x.gid), an = acc.konto ? '' : 'Melde dich oben bei Steam an. ';
      if (S.login) return `<div class="karte"><p><b>${acc.konto ? 'Du bist bei Steam angemeldet.' : 'Melde dich oben bei Steam an.'}</b></p>${acc.konto ? '<div class="balken lauf"><i></i></div><p>Steam lädt noch deine Spieleliste. Das dauert meistens unter einer Minute, danach geht es von selbst hierher zurück.</p>' : '<p>Danach geht es von selbst hierher zurück. Dein Passwort bekommt nur Steam.</p>'}</div><button data-a="quit">${acc.konto ? 'Nicht warten' : 'Abbrechen'}</button>`;
      return `<div class="karte"><p>${da ? `<b>${esc(x.n)} ist heruntergeladen.</b> Tippe auf „Fertig“, dann kannst du es starten.` : fertig(x) ? (an || 'Oben ist deine Steam-Bibliothek offen. ') + 'Tippe danach hier auf „Fertig“.' : `${an}Such ${x.gid ? esc(x.n) : 'dein Spiel'} oben in der Bibliothek und lade es herunter. Sobald es da ist, steht es hier.`}</p></div><button class="go big" data-a="quit">Fertig, zurück zur Startseite</button>` + steamliste();
    }
    const ab = absturz ? `<div class="karte"><p><b>${absturz.was === 'start' ? esc(x.n) + ' ist nicht gestartet.' : absturz.was === 'kopieren' ? 'Das Kopieren wurde unterbrochen.' : `${absturz.was === 'spiel' ? esc(x.n) : 'Die App'} wurde beim letzten Mal unerwartet beendet.`}</b></p><p>${absturz.was === 'start' ? '' : 'Grund laut Android: '}${esc(absturz.t)}</p>
      <p>${absturz.was === 'kopieren' ? 'Hol das Spiel einfach noch einmal. Es geht dort weiter, wo es aufgehört hat.' : absturz.voll && absturz.was === 'spiel' ? 'Es startet ab jetzt sparsamer. Schließe vorher auch andere Apps.' : 'Ein Bericht hilft, den Fehler zu finden.'}</p><div class="row"><button data-a="bericht" ${schreibt ? 'disabled' : ''}>${schreibt ? 'Bericht wird geschrieben …' : 'Bericht speichern'}</button><button data-a="abweg">Ausblenden</button></div></div>` : '';
    if (!fertig(x)) return ab + haken(false, 'Das Spiel fehlt noch', `Wähle den Ordner, in dem ${x.gid === CV.gid ? 'CodeVein.exe' : 'die EXE'} liegt.`) + quellen();
    const drm = brauchtSteam(x), ohne = drm && ohneSteam(x);
    return ab + haken(true, 'Spiel geladen', esc(label(x))) + (x.t === 'steam' || x.drm || x.gid ? haken(acc.konto, acc.konto ? 'Bei Steam angemeldet' : 'Noch nicht bei Steam angemeldet', !drm ? '' : ohne ? 'Viele Spiele starten auch ohne Anmeldung.' : 'Beim ersten Start scannst du dafür einmal einen QR-Code mit der Steam-App auf deinem Handy.') : '') +
      (ohne ? '<button class="go big" data-a="mitsteam">Mit Steam starten</button><button class="big" data-a="play">Ohne Steam starten</button>' : '<button class="go big" data-a="play">Starten</button>') +
      `<h2>Leistung</h2><div class="seg">${Object.entries(ART).map(([k, v]) => `<button data-a="art1" data-i="${k}" aria-pressed="${Object.entries(art(k, x)).every(([a, b]) => x[a] === b)}">${v[0]}<small>${v[1]}</small></button>`).join('')}</div>` +
      (mehr ? einzeln(x) : '<button data-a="mehr">Einzeln einstellen</button>') +
      (x.gid === CV.gid ? `<h2>Steam</h2><button data-a="online" aria-pressed="${!!x.online}">Echtes Steam im Hintergrund mitstarten</button><p><small>Lass das am besten an. Ohne bleibt Code Vein beim Starten an seinem Kopierschutz hängen, und Online-Koop geht nur damit.</small></p>` : '') + messungen(x) + (x.proj ? staende(x) : '') +
      `<h2>Spiel</h2><div class="row"><button data-a="pick" data-i="">Anderen Ordner wählen</button><button data-a="lib">Steam-Bibliothek</button><button data-a="opt">Optionen</button></div>`;
  },
  imspiel() {
    const x = g(); if (S.phase === 'pause') return `<p>Das Spiel ist angehalten.</p><button class="go big" data-a="weiter">Weiterspielen</button><p></p><button data-a="ende">${sure === 'ende' ? 'Wirklich beenden?' : 'Spiel beenden'}</button>`;
    return `<div class="werte"><div><small>FPS</small><b id="fps"></b></div><div><small>Prozessor</small><b id="cpu"></b></div><div><small>Grafik</small><b id="gpu"></b></div><div><small>Chip</small><b id="chip"></b></div></div>
      <div class="row"><button data-a="pause" style="flex:1">Anhalten</button><button data-a="mess" style="flex:1" ${mess ? 'disabled' : ''}>${mess ? 'Misst noch <span id="mrest"></span>' : '30 s messen'}</button><button data-a="ende" style="flex:1">${sure === 'ende' ? 'Wirklich?' : 'Beenden'}</button></div>
      ${S.einzeln ? `<div class="karte" style="margin-top:10px"><p>Mit dieser Grafikeinstellung ist unten kein Spielbild zu sehen. Die Knöpfe funktionieren trotzdem.</p></div><div class="row">${[['benutzen', 'Item benutzen'], ['weiter', 'Nächstes Item'], ['menü', 'Menü'], ['karte', 'Karte']].map(([k, n]) => `<button data-a="druck" data-i="${k}">${n}</button>`).join('')}</div>` : `<h2>Unterer Bildschirm</h2><div class="row"><button data-a="split" data-i="4">Ausschnitte anpassen</button><button data-a="still" aria-pressed="${!!S.still}">Oben einfrieren, wenn unten ein Menü offen ist</button></div>
      <p><small>Menü und Karte lassen sich mit zwei Fingern vergrößern und schieben.</small></p>`}
      <h2>Bericht</h2><button data-a="bericht" ${schreibt ? 'disabled' : ''}>${schreibt ? 'Bericht wird geschrieben …' : 'Bericht speichern'}</button>
      <p><small>Der Bericht hilft, die App genauer auf dein Spiel einzustellen. Spiele kurz, tippe dann hier. Er enthält technische Angaben und ein Bild des Spiels, keine Konten und keine Spieldateien. Er liegt danach unter Dokumente/Port-Bericht.zip.</small></p>
      <h2>Tastatur und Maus</h2><div class="row"><button data-a="tasten">Tasten und Maus</button><button data-a="tippen">Text tippen</button><button data-a="waffe">Waffe wechseln</button></div>${messungen(x)}`;
  },
  tasten() { return `<div id="pad">Maus: hier wischen<br>Antippen klickt</div><div class="tk"><button data-k="L" style="grid-column:span 3">Linke Maustaste</button><button data-k="R" style="grid-column:span 3">Rechte Maustaste</button>
    ${[['ESC', 'Esc'], ['TAB', 'Tab'], ['ENTER', 'Enter'], ['SPACE', 'Leer'], ['SHIFT_L', 'Shift'], ['CTRL_L', 'Strg'], ['LEFT', '←'], ['UP', '↑'], ['DOWN', '↓'], ['RIGHT', '→'], ['F4', 'F4'], ['F11', 'F11']].map(k => `<button data-k="${k[0]}">${k[1]}</button>`).join('')}</div>` },
  // Spielordner: gefundene Spiele, das gewählte Spiel bestätigen, kopieren
  waehlen() { return liste.map((f, i) => `<button class="li" data-a="choose" data-i="${i}"><b>${esc(f.n)}</b></button>`).join('') },
  pruefen() {
    if (cp) return `<h2>Wird in die App kopiert</h2><div class="balken"><i style="width:${cp.p}%"></i></div><p>${cp.p} %, ${cp.t}</p><p><small>${esc(cp.f)}</small></p><p>Lass die App so lange offen.</p><button data-a="stopcopy">Abbrechen</button>`;
    const f = fund, q = n => zahl((n / 1073741824).toFixed(1)) + ' GB', eng = f.free < f.size + 1073741824;
    return `<div class="karte"><p>Ordner: ${esc(f.pfad || f.ordner)}</p><p>Größe: ${q(f.size)}, in der App frei: ${q(f.free)}</p><p>Startet mit: ${esc(f.exe)}</p></div>` +
      (f.exen.length > 1 ? `<details><summary>Andere EXE nehmen</summary>${f.exen.slice(0, 30).map((e, i) => `<button class="li" data-a="exe" data-i="${i}">${esc(e)}</button>`).join('')}</details>` : '') +
      `<button class="go big" data-a="take" data-i="1" ${eng ? 'disabled' : ''}>In die App kopieren</button><p><small>${eng ? 'Dafür ist zu wenig Platz frei.' : 'Das dauert einige Minuten. Das Original bleibt, wo es ist, und du kannst es danach selbst löschen.'}</small></p>` +
      (f.pfad ? '<button data-a="take" data-i="0">Ordner dort lassen</button><p><small>Spart Platz, läuft aber weniger stabil.</small></p>' : '') + '<button data-a="pick" data-i="">Anderen Ordner wählen</button>';
  },
  spiele() { return st.games.map((x, i) => `<button class="li" data-a="wahl" data-i="${i}"><b>${esc(x.n)}</b>${esc(label(x))}</button>`).join('') + '<h2>Spiel hinzufügen</h2>' + quellen() },
  opt() { const x = g(); return `<div class="row">${S.zwei ? '<button data-a="swap">Bildschirme tauschen</button>' : ''}<button data-a="bericht" ${schreibt ? 'disabled' : ''}>Bericht speichern</button><button data-a="name">Umbenennen</button>${acc.konto ? `<button data-a="ab">${sure === 'ab' ? 'Wirklich abmelden?' : 'Steam abmelden'}</button>` : ''}<button data-a="weg">${sure === 'weg' ? 'Eintrag wirklich entfernen?' : 'Aus der Liste entfernen'}</button></div><p><small>Die Spieldateien bleiben beim Entfernen liegen.</small></p>
    <h2>Über die App</h2><p><small>Inoffizielles Fanprojekt, nicht von Bandai Namco, Valve oder GameNative. Der Windows-Teil ist GameNative 1.4.3 (GPL-3.0), leicht angepasst: ohne Werbung, Update-Hinweis und Nutzungsstatistik. Quellcode: github.com/Marukix3/port</small></p>` }
};
const TITEL = { waehlen: 'Welches Spiel?', spiele: 'Deine Spiele', opt: 'Optionen', tasten: 'Tasten und Maus' };
const titel = () => view === 'pruefen' ? fund.name + (cp ? '' : ' gefunden') : TITEL[view];
/** Zeile mit Haken oder leerem Kreis */
const haken = (ok, t, mehr) => `<p class="haken${ok ? ' ja' : ''}"><b>${t}</b>${mehr ? `<small>${mehr}</small>` : ''}</p>`;
/** Woher das Spiel kommen kann. Apps wie GameHub Lite geben ihre Spiele über Androids Ordnerauswahl her */
const quellen = () => apps.map(a => `<button class="go big" data-a="pick" data-i="${esc(a.a)}">Aus ${esc(a.n)} holen</button>`).join('') + `<button class="${apps.length ? '' : 'go '}big" data-a="pick" data-i="">Spielordner wählen</button><button class="big" data-a="lib">Über Steam laden</button>`;
const steamliste = () => (acc.spiele || []).length ? '<h2>Heruntergeladen</h2>' + acc.spiele.map((s, i) => `<button class="li exe" data-a="snimm" data-i="${i}"><b>${esc(s.n)}</b>Übernehmen</button>`).join('') : '';
const seg = (t, k, l) => `<p style="margin-bottom:2px">${t}</p><div class="seg">${l.map(([v, n]) => `<button data-a="set" data-i="${k}|${v}" aria-pressed="${g()[k] === v}">${n}</button>`).join('')}</div>`;
const einzeln = x => seg('Auflösung', 'breit', [[960, '540p'], [1280, '720p'], [1600, '900p'], [1920, '1080p']]) + seg('Höchste Bildrate', 'cap', [[30, '30'], [40, '40'], [60, '60'], [0, 'Frei']]) +
  seg('Höheres Bild, damit Anzeigen nur unten stehen', 'hoch', [[3, 'Automatisch'], [0, 'Aus'], [1, 'Normal'], [2, 'Groß']]) +
  (x.proj ? seg('Grafik im Spiel', 'tune', [[0, 'Original'], [1, 'Sparsam'], [2, 'Minimal']]) + seg('3D-Auflösung, Schrift bleibt scharf', 'scale', [[100, '100 %'], [85, '85 %'], [70, '70 %'], [55, '55 %']]) : '') + '<p><small>Gilt ab dem nächsten Start. Ruckelt es, senke zuerst die Grafik, dann die 3D-Auflösung.</small></p>';
const messungen = x => x.runs.length ? '<h2>Gemessen</h2>' + x.runs.map((r, i) => `<div class="run"><span>${esc(r.n)}</span><b>${zahl(r.f)} FPS</b><button data-a="runweg" data-i="${i}" aria-label="Messung löschen">×</button></div>`).join('') : '';
function staende(x) { const l = J(N.backups(P(x)), []); return `<h2>Spielstände</h2><button data-a="sichern">Jetzt sichern</button>` + l.slice(0, 4).map(n => `<div class="zwei" style="margin-top:8px"><span style="align-self:center">${esc(n)}</span><button data-a="holen" data-i="${esc(n)}">${sure === n ? 'Wirklich?' : 'Zurückholen'}</button></div>`).join('') + (l.length ? '' : '<p><small>Sicherungen landen in Dokumente/Port-Spielstände.</small></p>') }

// ---------- Zeichnen
function draw() {
  $('oben').hidden = role !== 'oben'; $('unten').hidden = role === 'oben'; if (role === 'oben') return obenauf();
  if (fremdes) { $('head').innerHTML = '<h1>Schau auf den anderen Bildschirm</h1>'; $('m').innerHTML = fremdes.split('\n').map((t, i) => i ? `<p><small>${esc(t)}</small></p>` : `<p>${esc(t)}</p>`).join('') + `<button data-a="zurueck">Zurück zur App</button>`; $('nav').innerHTML = last = ''; $('kb').hidden = true; return }
  if (!V[view] || (view === 'pruefen' && !fund)) view = 'start';
  const x = g(), key = view + x.id + S.phase, y = $('m').scrollTop, wurzel = view === 'start' || view === 'imspiel';
  $('head').innerHTML = (wurzel || cp ? '' : '<button data-a="back" aria-label="Zurück">‹</button>') + `<h1>${esc(wurzel ? x.n : titel())}</h1>` + (view === 'start' && S.phase === 'leer' ? '<button data-a="spiele">Spiele</button>' : '');
  $('m').innerHTML = E ? `<div class="feld" id="feld"></div>` : V[view](); $('m').scrollTop = key === last ? y : 0; last = key; $('kb').hidden = !E;
  $('nav').innerHTML = S.phase === 'spiel' && !S.einzeln && !E ? [['Items', 0], ['Menü', 1], ['Karte', 2], ['Mehr', 3], x.gid === CV.gid ? ['Alle Items', 5] : ['', 3]].map(([n, i]) => `<button data-a="split" data-i="${i}" ${n === 'Mehr' ? 'aria-current="page"' : ''}>${n}</button>`).join('') : '';
  werte(); if (E) feld();
}
/** Wie weit der Start ist: was gerade passiert, was als Nächstes kommt, und was man tun kann */
function lage() {
  const i = S.start || {}, x = g();
  return [esc(i.t || 'Das Spiel wird vorbereitet.') + (i.zeit ? ` Das läuft seit ${i.zeit}.` : ''),
    i.spaet ? 'Es ist immer noch kein Bild da. Du kannst noch warten. Sonst speichere einen Bericht, damit sich der Fehler finden lässt, und tippe dann auf „Abbrechen“.'
      : (i.vor ? esc(i.vor) + ` Jetzt läuft Grafikeinstellung ${i.weg} von ${i.wege}. ` : '') + (i.rest ? `${i.still ? 'Das Spiel tut gerade nichts. ' : ''}Kommt in ${i.rest} kein Bild, probiert die App von selbst die nächste Grafikeinstellung.`
        : i.lang ? esc(i.lang) : i.vor ? '' : 'Beim ersten Mal lädt die App den Windows-Teil herunter und richtet ihn ein. Das dauert einige Minuten.'),
    '<button data-a="quit">Abbrechen</button>' + (i.mehr && (i.still || i.s > (i.lang ? 900 : 90)) ? '<button data-a="next">Nächste Einstellung probieren</button>' : '') + (i.spaet || i.s > 300 ? `<button data-a="bericht" ${schreibt ? 'disabled' : ''}>${schreibt ? 'Bericht wird geschrieben …' : 'Bericht speichern'}</button>` : '')];
}
function stand() { if (!$('lage')) return; const [a, b, c] = lage(); $('lage').innerHTML = a; $('lage2').innerHTML = b; if ($('lage3').dataset.t !== c) { $('lage3').dataset.t = c; $('lage3').innerHTML = c } }
/** Alle Versuche sind durch, ohne dass ein Bild kam */
function gescheitert(t) { absturz = { t, was: 'start' }; if (role !== 'oben') { view = 'start'; draw() } setTimeout(tick, 200) }
/** Oben steht das Artwork, das auch der Steam-Shop zeigt. Die App lädt es auf dem Gerät, mitgeliefert wird es nicht. */
function artwork(x) {
  const b = x.gid && bild[x.gid]; if (x.gid && b === undefined) { bild[x.gid] = 0; N.art(x.gid) }
  $('oben').style.backgroundImage = b ? `linear-gradient(90deg,#000c,#0000 70%),url(${HOST}art/${x.gid}/hero)` : '';
  if (b > 1) $('logo').src = `${HOST}art/${x.gid}/logo`; $('logo').hidden = !(b > 1); $('oname').hidden = b > 1;
}
function abgemeldet() { konto(); if (role !== 'oben') toast('Abgemeldet. Beim nächsten Start scannst du einen neuen Code.'); draw() }
function artReady(gid, n) { bild[gid] = n; if (role === 'oben') draw() }
function obenauf() {
  const x = g(), b = [], an = S.phase === 'anmelden', c = an ? qr() : ''; artwork(x); $('oname').textContent = x.n;
  $('oben').classList.toggle('an', an); $('oqr').hidden = !c; $('oqr').innerHTML = c;
  $('otext').textContent = an ? anmelden() + (c ? '\nNur beim ersten Mal nötig, danach startet das Spiel von selbst.' : '') : startet() ? S.start && S.start.t || 'Wird vorbereitet …' : !fertig(x) ? 'Richte das Spiel unten ein.' : kurz(x) + (x.cap ? ', höchstens ' + x.cap + ' FPS' : '');
  if (an) b.push(['quit', 'Abbrechen']);
  else if (!startet()) { if (fertig(x)) b.push(...brauchtSteam(x) && ohneSteam(x) ? [['mitsteam', 'Mit Steam starten'], ['play', 'Ohne Steam starten']] : [['play', 'Starten']]); if (st.games.length > 1) b.push(['naechst', 'Anderes Spiel']) }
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

// ---------- Spielordner
/** Auf dem anderen Bildschirm ist gerade ein Fenster von Android offen, h sagt, was dort zu tun ist */
function fremd(h) { if (role !== 'unten') return; fremdes = h; draw(); if (!h) abholen() }
/** Holt ab, was in der Ordnerauswahl herauskam: ein Hinweis, mehrere Spiele oder ein Spiel */
function abholen() {
  if (role === 'oben') return; const o = J(N.picked(), null); if (!o) return;
  if (o.busy) return toast('Der Ordner wird angesehen …'); $('toast').hidden = true;
  if (o.say) { schreibt = false; draw(); return toast(o.say) }
  if (!o.spiele) { fund = { ...o, exe: o.exen[0] }; view = 'pruefen'; return draw() }
  const x = g(), i = o.spiele.findIndex(f => x.gid && f.gid === x.gid); liste = o.spiele; if (!fertig(x) && i >= 0) return A.choose(i); view = 'waehlen'; draw();
}
function copying(d, t, f) { const q = n => zahl((n / 1073741824).toFixed(1)); cp = { p: t ? Math.min(100, Math.floor(d / t * 100)) : 0, f, t: q(d) + ' von ' + q(t) + ' GB' }; if (view === 'pruefen') draw() }
/** Das Spiel liegt bereit. Es kommt in seinen eigenen Eintrag, ein schon eingerichtetes anderes Spiel bleibt */
function added(o) {
  const kopiert = cp, f = fund; cp = null; if (!o) return draw(); const m = o.app.match(/^STEAM_(\d+)$/), gid = f.gid || (m ? +m[1] : 0);
  let x = st.games.find(q => gid ? q.gid === gid : q.n === f.name) || (fertig(g()) || g().gid ? null : g()); const neu = !x || !fertig(x);
  if (!x) st.games.push(x = gid === CV.gid ? { ...CV, runs: [] } : NEU(f.name)); if (x.n === 'Neues Spiel') x.n = f.name;
  Object.assign(x, { t: 'exe', path: o.path, exe: f.exe, proj: o.proj, drm: f.drm ? 1 : 0, gid }); if (neu) Object.assign(x, art('mitte', x));
  st.sel = x.id; fund = absturz = null; view = 'start'; toast(kopiert ? 'Fertig kopiert.' : 'Der Ordner ist eingerichtet.'); save();
}
function backedUp(n) { if (role !== 'oben') { toast('Gesichert: ' + n); draw() } }
function reported(n) { schreibt = false; if (n) absturz = null; if (role !== 'oben') { if (n) toast('Fertig: Dokumente/' + n); draw() } }
function restored() { if (role !== 'oben') toast('Spielstand zurückgeholt. Der bisherige ist mitgesichert.') }

// ---------- Aktionen
function back() {
  if (E) return taste('fertig'); sure = ''; if (cp) return;
  if (S.phase === 'anmelden') { if (role !== 'unten') A.quit(); return }
  view = view === 'pruefen' && liste.length ? 'waehlen' : laeuft() ? 'imspiel' : 'start'; draw();
}
const A = {
  play, mitsteam: () => los(true), back, lib: () => N.library(), passwort: () => N.login(g().gid || 0), online: () => { g().online = +!g().online; save() },
  ab: () => { if (sure !== 'ab') { sure = 'ab'; return draw() } sure = ''; N.signOut(); toast('Du wirst abgemeldet …'); draw() }, next: () => { N.next(); setTimeout(tick, 400) }, druck: i => N.press(i), quit: () => { N.quit(); setTimeout(tick, 600) }, spiele: () => { view = 'spiele'; draw() }, opt: () => { view = 'opt'; sure = ''; draw() }, tasten: () => { view = 'tasten'; draw() },
  naechst: () => { st.sel = st.games[(st.games.indexOf(g()) + 1) % st.games.length].id; save() }, split: i => N.split(+i), waffe: () => N.press('waffe'), still: () => { N.still(!S.still); tick(); draw() },
  pause: () => { N.pause(true); setTimeout(tick, 250) }, weiter: () => { N.pause(false); setTimeout(tick, 250) },
  ende: () => { if (sure !== 'ende') { sure = 'ende'; return draw() } sure = ''; N.quit(); toast('Das Spiel wird beendet …'); draw() },
  mess: () => { mess = { bis: Date.now() + 30000 }; N.measureStart(); draw() }, runweg: i => { g().runs.splice(i, 1); save() },
  art1: i => { Object.assign(g(), art(i, g())); save() }, mehr: () => { mehr = true; draw() }, set: i => { const [k, v] = i.split('|'); g()[k] = +v; save() },
  wahl: i => { st.sel = st.games[i].id; view = 'start'; save() }, zurueck: () => N.front(), abweg: () => { absturz = null; draw() },
  pick: i => { liste = []; N.pick(i, (apps.find(a => a.a === i) || { n: '' }).n) }, choose: i => { toast('Das Spiel wird angesehen …'); N.choose(+i) }, exe: i => { fund.exe = fund.exen[i]; draw() },
  take: i => { if (cp) return; if (+i) cp = { p: 0, f: '', t: 'wird gestartet' }; N.take(!!+i); draw() }, stopcopy: () => N.stopCopy(),
  snimm: i => { const s = acc.spiele[i]; let x = g(); if (fertig(x) || (x.gid && x.gid !== s.gid)) { x = st.games.find(q => q.gid === s.gid && !fertig(q)) || st.games.find(q => q.t === 'steam' && q.gid === s.gid) || (s.gid === CV.gid ? { ...CV, runs: [] } : NEU(s.n)); if (!st.games.includes(x)) st.games.push(x); st.sel = x.id } Object.assign(x, { t: 'steam', gid: s.gid, n: x.id === 'codevein' ? x.n : s.n, proj: s.gid === CV.gid ? 'CodeVein' : x.proj }); view = 'start'; toast(s.n + ' ist eingerichtet.'); save() },
  name: () => tippen({ v: g().n, max: 40, fertig: v => { g().n = v.trim() || g().n; save(false) } }), tippen: () => tippen({ direkt: 1, fertig: () => { } }),
  bericht: () => { schreibt = true; N.report(); draw() }, sichern: () => N.backup(P(g())), holen: i => { if (sure !== i) { sure = i; return draw() } sure = ''; N.restore(P(g()), i); draw() },
  weg: () => { if (sure !== 'weg') { sure = 'weg'; return draw() } sure = ''; const x = g(); st.games = st.games.filter(q => q !== x); if (!st.games.length) st.games = [{ ...CV, runs: [] }]; st.sel = st.games[0].id; view = 'start'; save() }, swap: () => N.swap()
};
document.addEventListener('click', e => {
  const t = e.target.closest('[data-t]'); if (t && E) return taste(t.dataset.t);
  const b = e.target.closest('[data-a]'); if (!b) return; if (sure && !['ende', 'weg', 'holen', 'ab'].includes(b.dataset.a)) sure = ''; A[b.dataset.a](b.dataset.i);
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
function takt() { clearTimeout(uhr); tick(); uhr = setTimeout(takt, S.phase === 'anmelden' || (S.phase === 'spiel' || startet()) && role !== 'oben' ? 1000 : 2000) }
function shown() { for (const k in bild) if (!bild[k]) delete bild[k]; laden(); konto(); apps = J(N.apps(), []); fremdes = ''; uebernimm(); draw(); takt(); abholen() }
function gone() { clearTimeout(uhr); $('toast').hidden = true }
function setRole(r) { role = r; draw(); takt() }
laden(); konto(); apps = J(N.apps(), []); if (role !== 'oben') { absturz = J(N.crash(), null); if (absturz && absturz.voll && absturz.was === 'spiel') { g().mem = Math.min(2, (g().mem || 0) + 1); save(false) } } draw(); takt(); window.ready = true;
