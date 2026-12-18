/* "Phone screen" window: shows only the phone screen, for OBS Window Capture. */
(() => {
  const img = document.getElementById('img');
  const wait = document.getElementById('wait');
  let last = 0;
  window.__TAURI__.event.listen('screen_preview', (e) => {
    img.src = e.payload;
    last = Date.now();
    wait.classList.add('hidden');
  });
  setInterval(() => {
    if (Date.now() - last > 2500) { wait.classList.remove('hidden'); img.removeAttribute('src'); }
  }, 1000);
})();
