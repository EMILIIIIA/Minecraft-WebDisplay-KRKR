(percent => {
  'use strict';
  const key = Symbol.for('webdisplays.volume');
  if (window[key]) { window[key](percent); return; }
  if (percent === 100) return;
  const levels = new WeakMap();
  let ratio = 1;
  const adjust = el => {
    if (!(el instanceof HTMLMediaElement)) return;
    let s = levels.get(el);
    if (!s || Math.abs(el.volume - s.applied) > 0.0001) {
      s = {base: el.volume, applied: el.volume};
      levels.set(el, s);
    }
    const next = s.base * ratio;
    if (Math.abs(next - el.volume) > 0.0001) {
      s.applied = next;
      el.volume = next;
    }
  };
  const scan = root => root.querySelectorAll?.('audio,video').forEach(adjust);
  const onMedia = ev => adjust(ev.target);
  const observer = new MutationObserver(changes => {
    for (const change of changes) for (const node of change.addedNodes) {
      adjust(node); scan(node);
    }
  });
  observer.observe(document,{subtree:true,childList:true});
  for (const type of ['play','loadedmetadata','volumechange']) document.addEventListener(type,onMedia,true);
  window[key] = n => {
    ratio = Math.max(0,Math.min(n,100))/100;
    scan(document);
    if (ratio === 1) {
      observer.disconnect();
      for (const type of ['play','loadedmetadata','volumechange']) document.removeEventListener(type,onMedia,true);
      delete window[key];
    }
  };
  window[key](percent);
})
