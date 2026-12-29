/* Umzug zu Google Play (nur Direkt-Fassung): Adresse schicken, dann über den Play Store installieren. Erinnerung: Umzug.java */
(() => {
  if (!U) return;
  const MAIL = 'challengerhellcat727@gmail.com';
  const TEXT = 'Hallo Chris,\n\nbitte schalte mich für SicherWerk im Play Store frei.\n\nMeine Google-E-Mail-Adresse (die aus dem Play Store): ';
  const hint = on => on ? 'SicherWerk erinnert dich nicht mehr daran.' : 'Bis dahin erinnert dich SicherWerk alle zwei Tage.';
  function openMove() {
    const s = U.moveSent();
    LS.set('moveSeen', VER);
    openSheet('SicherWerk zieht um', '<p>Neue Versionen gibt es ab jetzt nur noch über Google Play. Diese hier ist die letzte auf dem bisherigen Weg.</p>' +
      '<div class="sec-t">1 · Adresse schicken</div><p>Schick Chris die E-Mail-Adresse, mit der du im Play Store angemeldet bist. Ohne sie bekommst du keine Updates mehr. Hast du sie schon geschickt, schalte einfach „Adresse geschickt“ ein.</p>' +
      '<button class="btn solid wide" data-move="mail">Adresse per E-Mail schicken</button><button class="btn wide" data-move="share">Per WhatsApp oder anders schicken</button>' +
      '<label class="set" style="margin-top:8px"><div class="l">Adresse geschickt<small id="mvHint">' + hint(s) + '</small></div><span class="sw"><input type="checkbox" id="mvSent" ' + (s ? 'checked' : '') + '><span></span></span></label>' +
      '<div class="sec-t">2 · Im Play Store installieren</div><p>Sobald Chris dich freigeschaltet hat: Link öffnen, Einladung annehmen und installieren. Lösche diese App vorher nicht, dann bleiben deine Einstellungen und der Sicherungsverlauf erhalten.</p>' +
      '<button class="btn wide" data-move="play">Link zum Play Store öffnen</button>' +
      '<p class="muted" style="font-size:12.5px;margin-top:18px">Du findest das jederzeit unter Einstellungen → Updates.</p>');
    $('#sheet .sheet-in').scrollTop = 0;
  }
  document.addEventListener('click', e => {
    const b = e.target.closest('[data-move]'); if (!b) return;
    const a = b.dataset.move;
    if (a === 'open') return openMove();
    if (a === 'play') return N.openUrl(U.playLink());
    if (a === 'share') return N.share('Adresse an Chris schicken', TEXT);
    if (!U.mail(MAIL, 'SicherWerk: Adresse für den Play Store', TEXT)) toast('Keine E-Mail-App gefunden – bitte an ' + MAIL + ' schreiben');
  });
  document.addEventListener('change', e => {
    if (e.target.id !== 'mvSent') return;
    e.stopPropagation(); U.setMoveSent(e.target.checked); $('#mvHint').textContent = hint(e.target.checked);
  }, true);
  // Bei jedem Start einmal, bis die Adresse geschickt ist; nach dem Update auf jeden Fall einmal, damit alle den Play-Link sehen.
  // Wartet, bis Startanimation, Neuigkeiten und andere Fenster zu sind.
  const t0 = Date.now(), iv = setInterval(() => {
    if (U.moveSent() && LS.get('moveSeen', '') === VER || Date.now() - t0 > 90000) return clearInterval(iv);
    if ($('#splash') || document.hidden || ['#news', '#upd', '#sheet', '#fb'].some(s => !$(s).hidden)) return;
    clearInterval(iv); openMove();
  }, 700);
})();
