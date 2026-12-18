/* LinkLens desktop UI */
const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;

const PLAY_URL = 'https://play.google.com/store/apps/details?id=app.linklens.android';
const VBCABLE_URL = 'https://vb-audio.com/Cable/';

const S = {
  page: 'home',
  state: null,
  stats: null,
  lastStats: null,
  fps: 0,
  kbps: 0,
  preview: null,
  screenPreview: null,
  phone: null,
  onboardStep: 0,
  busy: false,
  xfer: { connected: false, items: [], messages: [], receive_dir: '' },
  unread: 0,
  dragging: false,
};

const $ = (sel) => document.querySelector(sel);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

function toast(msg) {
  const el = document.createElement('div');
  el.className = 'toast';
  el.textContent = msg;
  $('#toasts').appendChild(el);
  setTimeout(() => el.remove(), 3200);
}

function openUrl(url) {
  window.__TAURI__.opener.openUrl(url).catch(() => {});
}

async function copy(text) {
  try { await navigator.clipboard.writeText(text); toast(t('copied')); } catch { /* ignore */ }
}

async function refresh() {
  S.state = await invoke('get_state');
  LANG = S.state.settings.language || 'en';
  render();
}

async function saveSettings(patch, quiet) {
  S.state = await invoke('update_settings', { patch });
  LANG = S.state.settings.language || 'en';
  if (!quiet) toast(t('toast_saved'));
  render();
}

async function control(cmd, value) {
  await invoke('send_control', { cmd, value: value ?? null });
}

/* ---------- Rendering ---------- */

function render() {
  if (!S.state) return;
  renderSidebar();
  const st = S.state;
  if (!st.settings.onboarding_done) {
    renderOnboarding();
  } else {
    $('#onboard').classList.add('hidden');
  }
  const pages = { home: pageHome, screen: pageScreen, share: pageShare, camera: pageCamera, audio: pageAudio, setup: pageSetup, obs: pageObs, settings: pageSettings };
  // Keep a half-typed message when the page re-renders
  const ta = $('#shareText');
  const draft = ta ? ta.value : null;
  $('#main').innerHTML = (pages[S.page] || pageHome)();
  if (draft !== null && $('#shareText')) $('#shareText').value = draft;
  bindPage();
}

function renderSidebar() {
  const nav = [
    ['home', 'home', t('nav_home')],
    ['screen', 'monitor', t('nav_screen')],
    ['share', 'share', t('nav_share')],
    ['camera', 'camera', t('nav_camera')],
    ['audio', 'mic', t('nav_audio')],
    ['setup', 'wrench', t('nav_setup')],
    ['obs', 'layers', t('nav_obs')],
    ['settings', 'settings', t('nav_settings')],
  ];
  const sess = S.state.session;
  const needsSetup = !S.state.vcam.ready || !S.state.audio.mic_ready;
  $('#nav').innerHTML = nav
    .map(([id, ic, label]) => `<button class="nav-btn ${S.page === id ? 'active' : ''}" data-nav="${id}">${icon(ic)}<span style="flex:1">${label}</span>${id === 'setup' && needsSetup ? '<span class="dot wait"></span>' : ''}${id === 'share' && S.unread ? `<span class="badge-count">${S.unread}</span>` : ''}${id === 'screen' && isScreen() ? '<span class="dot on"></span>' : ''}</button>`)
    .join('');
  $('#conn').innerHTML = sess
    ? `<span class="dot on"></span><div><b>${esc(sess.device_name)}</b><div class="muted small">${t('status_connected')}</div></div>`
    : `<span class="dot wait"></span><div><b>${t('status_waiting')}</b><div class="muted small">${esc(S.state.pc_name)}</div></div>`;
  document.querySelectorAll('[data-nav]').forEach((b) => (b.onclick = () => { S.page = b.dataset.nav; if (S.page === 'share') S.unread = 0; render(); }));
}

function connectCard(compact) {
  const st = S.state;
  return `
  <div class="card">
    <div class="connect">
      <div class="qr-box">${st.qr_svg}</div>
      <div>
        <h3 style="font-size:18px;margin-bottom:6px">${icon('qr')} ${t('connect_title')}</h3>
        <p class="muted" style="margin:0 0 16px">${t('connect_sub')}</p>
        <ol class="steps">
          <li><span class="num">1</span><div>${t('step1')}</div></li>
          <li><span class="num">2</span><div>${t('step2')}</div></li>
          <li><span class="num">3</span><div>${t('step3')}</div></li>
        </ol>
        <div class="muted small" style="margin-bottom:8px">${t('or_pick')}</div>
        <div class="pin-row">
          <span class="pin">${esc(st.pin)}</span>
          <span style="flex:1"></span>
          <button class="btn sm" id="newPin">${icon('refresh', 14)} ${t('new_pin')}</button>
        </div>
        ${compact ? '' : `
        <div style="margin-top:14px" class="muted small">${t('manual_ip')}</div>
        <div class="ip-list">${st.ips.map((ip) => `<span class="chip mono">${icon('wifi', 14)} ${esc(ip)}:${st.port}</span>`).join('') || '<span class="chip warn">No network</span>'}</div>`}
      </div>
    </div>
  </div>`;
}

function statsRow() {
  const s = S.stats || {};
  const ps = S.phone || {};
  const res = s.width ? `${s.width}×${s.height}` : '—';
  const lat = s.latency_us ? `${Math.round(s.latency_us / 2000)} ms` : '—';
  const bat = ps.battery != null ? `${ps.battery}%${ps.charging ? ' ⚡' : ''}` : '—';
  const br = S.kbps ? (S.kbps > 1000 ? `${(S.kbps / 1000).toFixed(1)} Mbps` : `${Math.round(S.kbps)} kbps`) : '—';
  return `<div class="stats">
    <div class="stat"><b>${res}</b><span>${t('stats_res')}</span></div>
    <div class="stat"><b>${S.fps ? S.fps.toFixed(0) : '—'}</b><span>${t('stats_fps')}</span></div>
    <div class="stat"><b>${br}</b><span>${t('stats_bitrate')}</span></div>
    <div class="stat"><b>${lat}</b><span>${t('stats_latency')}</span></div>
    <div class="stat"><b>${bat}</b><span>${t('stats_battery')}</span></div>
  </div>`;
}

/** The phone is sharing its screen (not the camera). */
function isScreen() {
  const sess = S.state && S.state.session;
  const c = sess && sess.config;
  if (!c) return false;
  return !!((c.screen && c.screen.enabled) || (c.video && c.video.enabled && c.video.facing === 'screen'));
}
/** Old phone apps send the screen in place of the camera (one stream). */
function legacyScreen() {
  const c = S.state && S.state.session && S.state.session.config;
  return !!(c && c.video && c.video.enabled && c.video.facing === 'screen' && !(c.screen && c.screen.enabled));
}

function screenPreviewBox() {
  if (legacyScreen()) return previewBox();
  const st = S.state;
  let inner;
  if (!st.settings.preview_enabled) inner = `<div class="empty">${icon('video', 36)}<div>${t('preview_off')}</div></div>`;
  else if (isScreen() && S.screenPreview) inner = `<img id="spv" src="${S.screenPreview}" alt="">`;
  else inner = `<div class="empty">${icon('monitor', 36)}<div>${t('screen_off_hint')}</div></div>`;
  return `<div class="preview">${inner}${isScreen() ? '<div class="overlay"><span class="live">LIVE</span></div>' : ''}</div>`;
}

function goFullscreen() {
  const el = document.querySelector('#screenBox .preview') || document.querySelector('.preview');
  if (el && el.requestFullscreen) el.requestFullscreen().catch(() => {});
}

function screenCard() {
  return `<div class="card screen-card">
    <div class="row between">
      <h3 style="margin:0">${icon('monitor')} ${t('screen_live')}</h3>
      <div class="row">
        <button class="btn sm" data-fullscreen>${icon('external', 14)} ${t('fullscreen')}</button>
        <button class="btn sm primary" data-nav-go="screen">${t('open_screen')}</button>
      </div>
    </div>
    <p class="muted small" style="margin:8px 0 0">${legacyScreen() ? t('screen_obs_tip') : t('screen_sep_tip')}</p>
  </div>`;
}

function pageScreen() {
  const on = isScreen();
  return `
    <h1 class="page-title">${t('screen_title')}</h1>
    <p class="page-sub">${t('screen_sub')}</p>
    <div class="grid two">
      <div class="card" id="screenBox">${screenPreviewBox()}
        <div class="row" style="margin-top:12px;justify-content:flex-end">
          <button class="btn" id="screenWin">${icon('external', 16)} ${t('screen_window')}</button>
          <button class="btn" data-fullscreen ${on ? '' : 'disabled'}>${icon('monitor', 16)} ${t('fullscreen')}</button>
        </div>
      </div>
      <div class="grid" style="align-content:start">
        ${legacyScreen() ? `<div class="tip" style="margin:0">${icon('alert')}<div>${t('screen_old_phone')}</div></div>` : ''}
        <div class="card">
          <h3>${icon('layers')} ${t('screen_obs_title')}</h3>
          <p class="muted small" style="margin-top:0">${t('screen_obs_text')}</p>
          ${S.state.obs_screen_url ? `<div class="code"><span class="ellipsis">${esc(S.state.obs_screen_url)}</span><button class="btn sm" data-copy="${esc(S.state.obs_screen_url)}">${icon('copy', 14)}</button></div>` : ''}
          <ol class="steps" style="margin-top:12px">
            <li><span class="num">1</span><div>${t('screen_obs1')}</div></li>
            <li><span class="num">2</span><div>${t('screen_obs2')}</div></li>
            <li><span class="num">3</span><div>${t('screen_step3')}</div></li>
          </ol>
          <p class="muted small" style="margin:6px 0 0">${t('screen_obs_window')}</p>
        </div>
        <div class="card">
          <div class="toggle-row"><div class="grow"><div><b>${t('screen_on_vcam')}</b></div><div>${t('screen_on_vcam_sub')}</div></div>
            <label class="switch"><input type="checkbox" data-setting="screen_on_vcam" ${S.state.settings.screen_on_vcam ? 'checked' : ''}><span></span></label></div>
        </div>
      </div>
    </div>`;
}

function previewBox() {
  const st = S.state;
  const sess = st.session;
  const videoOn = sess && sess.config && sess.config.video && sess.config.video.enabled;
  let inner;
  if (!st.settings.preview_enabled) {
    inner = `<div class="empty">${icon('video', 36)}<div>${t('preview_off')}</div></div>`;
  } else if (videoOn && S.preview) {
    inner = `<img id="pv" src="${S.preview}" alt="">`;
  } else if (sess && !videoOn) {
    inner = `<div class="empty">${icon('camera', 36)}<div>${t('no_video')}</div></div>`;
  } else {
    inner = `<div class="empty">${icon('phone', 36)}<div>${t('status_waiting')}…</div></div>`;
  }
  const badges = videoOn ? `<div class="overlay"><span class="live">LIVE</span>${S.stats && S.stats.vcam_device ? `<span class="badge-dark">${icon('video', 12)} ${esc(S.stats.vcam_device)}</span>` : ''}</div>` : '';
  return `<div class="preview">${inner}${badges}</div>`;
}

function outputsCard() {
  const st = S.state;
  const s = st.settings;
  const sess = st.session;
  const row = (key, ic, title, sub, checked) => `
    <div class="toggle-row">
      <div class="tile-ic">${icon(ic)}</div>
      <div class="grow"><div><b>${title}</b></div><div>${sub}</div></div>
      <label class="switch"><input type="checkbox" data-setting="${key}" ${checked ? 'checked' : ''}><span></span></label>
    </div>`;
  const vSub = (S.stats && S.stats.vcam_device) ? esc(S.stats.vcam_device) : (st.vcam.ready ? esc(st.vcam.detail) : `<span style="color:var(--warn)">${t('needs_setup')}</span>`);
  const mSub = sess && sess.mic_device ? esc(sess.mic_device) : (st.audio.mic_ready ? esc(st.os === 'windows' ? 'CABLE Output' : 'LinkLens Virtual Mic') : `<span style="color:var(--warn)">${t('needs_setup')}</span>`);
  const spSub = sess && sess.speaker_device ? esc(sess.speaker_device) : esc(st.audio.speaker_detail);
  return `<div class="card">
    <h3>${icon('sparkles')} ${t('outputs')}</h3>
    ${row('vcam_enabled', 'video', t('out_vcam'), vSub, s.vcam_enabled)}
    ${row('mic_enabled', 'mic', t('out_mic'), mSub, s.mic_enabled)}
    ${row('speaker_enabled', 'speaker', t('out_spk'), spSub, s.speaker_enabled)}
  </div>`;
}

function pageHome() {
  const st = S.state;
  const sess = st.session;
  if (!sess) {
    return `
      <h1 class="page-title">${t('nav_home')}</h1>
      <p class="page-sub">${t('ob_welcome_sub')}</p>
      <div class="grid">
        ${connectCard(false)}
        <div class="grid" style="grid-template-columns:repeat(auto-fit,minmax(300px,1fr))">
          ${outputsCard()}
          ${setupSummary()}
          <div class="card">
            <h3>${icon('usb')} ${t('usb_title')}</h3>
            <p class="muted" style="margin-top:0">${t('usb_text')}</p>
            <div class="code"><span>adb reverse tcp:${st.port} tcp:${st.port}</span><button class="btn sm" data-copy="adb reverse tcp:${st.port} tcp:${st.port}">${icon('copy', 14)}</button></div>
          </div>
        </div>
      </div>`;
  }
  return `
    <div class="row between" style="margin-bottom:18px">
      <div>
        <h1 class="page-title">${esc(sess.device_name)}</h1>
        <p class="page-sub" style="margin:0">${esc(sess.model)} · ${esc(sess.address)}</p>
      </div>
      <button class="btn danger" id="disconnect">${icon('power', 16)} ${t('disconnect')}</button>
    </div>
    ${isScreen() ? screenCard() : ''}
    <div class="grid two">
      <div class="card">${previewBox()}${statsRow()}</div>
      <div class="grid" style="align-content:start">${outputsCard()}${legacyScreen() ? '' : quickControls()}</div>
    </div>`;
}

function setupSummary() {
  const st = S.state;
  const item = (ok, label) => `<div class="row" style="padding:6px 0">${ok ? `<span class="chip ok">${icon('check', 14)} ${t('ready')}</span>` : `<span class="chip warn">${icon('alert', 14)} ${t('needs_setup')}</span>`}<span>${label}</span></div>`;
  return `<div class="card">
    <h3>${icon('shield')} ${t('setup_title')}</h3>
    ${item(st.vcam.ready, t('vcam'))}
    ${item(st.audio.mic_ready, t('vmic'))}
    ${item(st.audio.speaker_ready, t('vspk'))}
    ${(!st.vcam.ready || !st.audio.mic_ready) ? `<button class="btn primary" style="margin-top:10px;width:100%" data-nav-go="setup">${icon('wrench', 16)} ${t('nav_setup')}</button>` : ''}
  </div>`;
}

function quickControls() {
  const p = S.phone || {};
  const s = S.state.settings;
  return `<div class="card">
    <h3>${icon('camera')} ${t('cam_controls')}</h3>
    <div class="ctrl-grid">
      <button class="ctrl" data-ctl="switch_camera">${icon('refresh')}${t('switch_cam')}</button>
      <button class="ctrl ${p.torch ? 'on' : ''}" data-ctl="torch" data-val="${!p.torch}">${icon('flashlight')}${t('torch')}</button>
      <button class="ctrl ${s.mirror ? 'on' : ''}" data-toggle="mirror">${icon('flipH')}${t('mirror')}</button>
      <button class="ctrl" data-rotate>${icon('rotate')}${t('rotate')} ${s.rotation}°</button>
    </div>
    ${p.zoom_max > 1 ? `<div class="slider-row"><span class="row">${icon('zoom', 16)} ${t('zoom')}</span><input type="range" id="zoom" min="1" max="${Math.min(p.zoom_max, 10)}" step="0.1" value="${p.zoom || 1}"><span id="zoomv">${(p.zoom || 1).toFixed(1)}×</span></div>` : ''}
    ${p.exposure_max > p.exposure_min ? `<div class="slider-row"><span class="row">${icon('sun', 16)} ${t('exposure')}</span><input type="range" id="exposure" min="${p.exposure_min}" max="${p.exposure_max}" step="1" value="${p.exposure || 0}"><span id="expv">${p.exposure || 0}</span></div>` : ''}
  </div>`;
}

function pageCamera() {
  const s = S.state.settings;
  return `
    <h1 class="page-title">${t('nav_camera')}</h1>
    <p class="page-sub">${t('obs_tip')}</p>
    <div class="grid two">
      <div class="card">${previewBox()}${statsRow()}</div>
      <div class="grid" style="align-content:start">
        ${quickControls()}
        <div class="card">
          <h3>${icon('rotate')} ${t('rotate')} / ${t('mirror')}</h3>
          <div class="ctrl-grid">
            ${[0, 90, 180, 270].map((r) => `<button class="ctrl ${s.rotation === r ? 'on' : ''}" data-rot="${r}">${icon('rotate')}${r}°</button>`).join('')}
          </div>
          <div class="ctrl-grid" style="margin-top:10px;grid-template-columns:1fr 1fr">
            <button class="ctrl ${s.mirror ? 'on' : ''}" data-toggle="mirror">${icon('flipH')}${t('mirror')}</button>
            <button class="ctrl ${s.flip ? 'on' : ''}" data-toggle="flip">${icon('flipV')}${t('flip')}</button>
          </div>
          <div class="ctrl-grid" style="margin-top:10px;grid-template-columns:1fr">
            <button class="ctrl" data-ctl="focus_auto">${icon('focus')}${t('autofocus')}</button>
          </div>
          <div class="toggle-row" style="margin-top:8px"><div class="grow"><div><b>${t('auto_rotate')}</b></div><div>${t('auto_rotate_sub')}</div></div>
            <label class="switch"><input type="checkbox" data-setting="auto_rotate" ${s.auto_rotate ? 'checked' : ''}><span></span></label></div>
        </div>
      </div>
    </div>`;
}

function pageAudio() {
  const st = S.state;
  const s = st.settings;
  const win = st.os === 'windows';
  return `
    <h1 class="page-title">${t('audio_title')}</h1>
    <p class="page-sub">${t('ob_feat_mic_sub')}</p>
    <div class="grid halves">
      <div class="card">
        <h3>${icon('mic')} ${t('mic_section')}</h3>
        <div class="toggle-row"><div class="grow"><div><b>${t('out_mic')}</b></div><div>${esc(st.audio.mic_detail)}</div></div>
          <label class="switch"><input type="checkbox" data-setting="mic_enabled" ${s.mic_enabled ? 'checked' : ''}><span></span></label></div>
        <div class="tip">${icon('help')}<div>${win ? t('mic_help_win') : t('mic_help_linux')}</div></div>
        ${!st.audio.mic_ready && win ? `<button class="btn primary" style="margin-top:14px" data-url="${VBCABLE_URL}">${icon('download', 16)} ${t('btn_vbcable')}</button>` : ''}
      </div>
      <div class="card">
        <h3>${icon('speaker')} ${t('spk_section')}</h3>
        <div class="toggle-row"><div class="grow"><div><b>${t('out_spk')}</b></div><div>${esc(st.audio.speaker_detail)}</div></div>
          <label class="switch"><input type="checkbox" data-setting="speaker_enabled" ${s.speaker_enabled ? 'checked' : ''}><span></span></label></div>
        ${win ? `<div class="tip">${icon('help')}<div>${t('spk_help_win')}</div></div>` : `
          <label class="field" style="margin-top:14px">${t('spk_mode')}
            <select id="spkMode">
              <option value="phone" ${!s.speaker_mirror ? 'selected' : ''}>${t('spk_mode_phone')}</option>
              <option value="mirror" ${s.speaker_mirror ? 'selected' : ''}>${t('spk_mode_mirror')}</option>
            </select></label>`}
      </div>
    </div>`;
}

function pageSetup() {
  const st = S.state;
  const win = st.os === 'windows';
  const badge = (ok) => ok ? `<span class="chip ok">${icon('check', 14)} ${t('ready')}</span>` : `<span class="chip warn">${icon('alert', 14)} ${t('needs_setup')}</span>`;
  let vcamAction = '';
  if (st.vcam.fix === 'win_register') vcamAction = `<button class="btn primary" id="setupVcam">${icon('shield', 16)} ${t('btn_register')}</button>`;
  if (st.vcam.fix === 'linux_setup') vcamAction = `<button class="btn primary" id="setupVcam">${icon('wrench', 16)} ${t('btn_setup_vcam')}</button>`;
  if (st.vcam.fix === 'linux_install') vcamAction = `
    <p>${t('linux_install_help')}</p>
    <div class="code"><span>sudo apt install v4l2loopback-dkms</span><button class="btn sm" data-copy="sudo apt install v4l2loopback-dkms">${icon('copy', 14)}</button></div>
    <div class="code" style="margin-top:6px"><span>sudo dnf install akmod-v4l2loopback</span><button class="btn sm" data-copy="sudo dnf install akmod-v4l2loopback">${icon('copy', 14)}</button></div>
    <div class="code" style="margin:6px 0 10px"><span>sudo pacman -S v4l2loopback-dkms</span><button class="btn sm" data-copy="sudo pacman -S v4l2loopback-dkms">${icon('copy', 14)}</button></div>
    <button class="btn primary" id="setupVcam">${icon('wrench', 16)} ${t('btn_setup_vcam')}</button>`;
  return `
    <h1 class="page-title">${t('setup_title')}</h1>
    <p class="page-sub">${t('setup_sub')}</p>
    <div class="card">
      <div class="status-item"><div class="tile-ic">${icon('video')}</div><div class="grow">
        <div class="row between"><b>${t('vcam')}</b>${badge(st.vcam.ready)}</div>
        <p>${esc(st.vcam.detail)}${st.vcam_error && st.vcam.ready ? `<br><span style="color:var(--danger)">${esc(st.vcam_error)}</span>` : ''}</p>${vcamAction}</div></div>
      <div class="status-item"><div class="tile-ic">${icon('mic')}</div><div class="grow">
        <div class="row between"><b>${t('vmic')}</b>${badge(st.audio.mic_ready)}</div>
        <p>${esc(st.audio.mic_detail)}</p>
        ${st.audio.mic_fix === 'win_vbcable' ? `<button class="btn primary" data-url="${VBCABLE_URL}">${icon('download', 16)} ${t('btn_vbcable')}</button> <button class="btn" id="recheck">${icon('refresh', 16)}</button>` : ''}</div></div>
      <div class="status-item"><div class="tile-ic">${icon('speaker')}</div><div class="grow">
        <div class="row between"><b>${t('vspk')}</b>${badge(st.audio.speaker_ready)}</div>
        <p>${esc(st.audio.speaker_detail)}</p></div></div>
    </div>`;
}

function pageObs() {
  const win = S.state.os === 'windows';
  return `
    <h1 class="page-title">${t('obs_title')}</h1>
    <p class="page-sub">OBS Studio · Zoom · Google Meet · Microsoft Teams · Discord</p>
    <div class="grid halves guide">
      <div class="card"><h3>${icon('video')} ${t('obs_cam')}</h3><ol><li>${t('obs_cam_1')}</li><li>${t('obs_cam_2')}</li><li>${t('obs_cam_3')}</li></ol></div>
      <div class="card"><h3>${icon('mic')} ${t('obs_mic')}</h3><ol><li>${t('obs_mic_1')}</li><li>${win ? t('mic_help_win') : t('mic_help_linux')}</li></ol></div>
      <div class="card"><h3>${icon('monitor')} ${t('obs_other')}</h3><ol><li>${t('obs_other_1')}</li></ol></div>
      <div class="card"><h3>${icon('activity')} FPS</h3><div class="tip" style="margin:0">${icon('sparkles')}<div>${t('obs_tip')}</div></div></div>
    </div>`;
}

function pageSettings() {
  const s = S.state.settings;
  return `
    <h1 class="page-title">${t('settings_title')}</h1>
    <p class="page-sub">LinkLens ${esc(S.state.version)}</p>
    <div class="grid halves">
      <div class="card">
        <label class="field">${t('pc_name')}<input type="text" id="pcName" value="${esc(s.pc_name)}" maxlength="40"></label>
        <label class="field">${t('language')}
          <select id="lang"><option value="en" ${s.language === 'en' ? 'selected' : ''}>English</option><option value="bn" ${s.language === 'bn' ? 'selected' : ''}>বাংলা</option></select></label>
        <div class="toggle-row"><div class="grow"><b>${t('show_preview')}</b></div><label class="switch"><input type="checkbox" data-setting="preview_enabled" ${s.preview_enabled ? 'checked' : ''}><span></span></label></div>
        <div class="toggle-row"><div class="grow"><div><b>${t('close_to_tray')}</b></div><div>${t('close_to_tray_sub')}</div></div><label class="switch"><input type="checkbox" data-setting="close_to_tray" ${s.close_to_tray ? 'checked' : ''}><span></span></label></div>
        <div class="toggle-row"><div class="grow"><b>${t('remember')}</b></div><label class="switch"><input type="checkbox" data-setting="remember_devices" ${s.remember_devices ? 'checked' : ''}><span></span></label></div>
        <button class="btn primary" id="saveName" style="margin-top:12px">${t('save')}</button>
      </div>
      <div class="card">
        <h3>${icon('phone')} ${t('trusted')}</h3>
        ${s.trusted.length ? s.trusted.map((d) => `<div class="toggle-row"><div class="tile-ic">${icon('phone')}</div><div class="grow"><b>${esc(d.name)}</b></div><button class="btn sm danger" data-forget="${esc(d.id)}">${t('forget')}</button></div>`).join('') : `<p class="muted">${t('none')}</p>`}
        <h3 style="margin-top:20px">${icon('help')} ${t('about')}</h3>
        <p class="muted" style="margin:0 0 10px">${t('version')} ${esc(S.state.version)} · ${t('port')} ${S.state.port}</p>
        <div class="row"><button class="btn sm" data-url="${S.state.site_url}">${icon('globe', 14)} ${t('download_page')}</button>
        <button class="btn sm" data-onboard-again>${icon('play', 14)} ${t('get_started')}</button></div>
      </div>
    </div>`;
}

/* ---------- Share (files, folders, text & links) ---------- */

const URL_RE = /\bhttps?:\/\/[^\s<>"']+/i;

function fmtBytes(n) {
  if (!n) return '0 B';
  const u = ['B', 'KB', 'MB', 'GB', 'TB'];
  const i = Math.min(u.length - 1, Math.floor(Math.log(n) / Math.log(1024)));
  return `${(n / 1024 ** i).toFixed(i ? 1 : 0)} ${u[i]}`;
}

function linkify(text) {
  return esc(text).replace(/\bhttps?:\/\/[^\s<>"']+/gi, (u) => `<a href="#" data-link="${u}">${u}</a>`);
}

function messagesHtml() {
  const ms = S.xfer.messages;
  if (!ms.length) return `<p class="muted">${t('no_messages')}</p>`;
  return ms.map((m, i) => {
    const url = (m.text.match(URL_RE) || [])[0];
    return `<div class="msg ${m.dir}">
      <div class="msg-head">${icon(m.dir === 'in' ? 'arrowDown' : 'arrowUp', 14)} ${m.dir === 'in' ? t('from_phone') : t('to_phone')}
        <span class="muted small">${new Date(m.at_ms).toLocaleTimeString()}</span></div>
      <div class="msg-text">${linkify(m.text)}</div>
      <div class="row msg-actions">
        <button class="btn sm" data-copy-msg="${i}">${icon('copy', 14)} ${t('copy')}</button>
        ${url ? `<button class="btn sm" data-open-link="${esc(url)}">${icon('external', 14)} ${t('open')}</button>` : ''}
      </div>
    </div>`;
  }).join('');
}

function transfersHtml() {
  const items = S.xfer.items;
  if (!items.length) return `<p class="muted">${t('no_transfers')}</p>`;
  return items.map((it) => {
    const pct = it.bytes ? Math.min(100, Math.floor((it.bytes_done / it.bytes) * 100)) : (it.state === 'done' ? 100 : 0);
    const stKey = it.state === 'active' && it.dir === 'in' ? 'st_active_in' : `st_${it.state}`;
    const chip = it.state === 'done' ? 'ok' : it.state === 'failed' ? 'warn' : '';
    const live = it.state === 'active' || it.state === 'queued';
    return `<div class="xfer ${it.state}">
      <div class="tile-ic">${icon(it.files > 1 ? 'folder' : 'file')}</div>
      <div class="grow">
        <div class="row between"><b class="ellipsis">${icon(it.dir === 'in' ? 'arrowDown' : 'arrowUp', 14)} ${esc(it.name)}</b>
          <span class="chip ${chip}">${t(stKey)}${it.state === 'active' ? ` ${pct}%` : ''}</span></div>
        <div class="bar"><i style="width:${pct}%"></i></div>
        <div class="muted small">${fmtBytes(it.bytes_done)} / ${fmtBytes(it.bytes)}${it.files > 1 ? ` · ${it.files_done}/${it.files} ${t('files_n')}` : ''}${it.error ? ` · <span style="color:var(--danger)">${esc(it.error)}</span>` : ''}</div>
      </div>
      ${live ? `<button class="btn sm" data-cancel="${esc(it.id)}">${icon('x', 14)} ${t('cancel')}</button>` : ''}
      ${it.dir === 'in' && it.state === 'done' && it.path ? `<button class="btn sm" data-reveal="${esc(it.path)}">${icon('folder', 14)} ${t('show')}</button>` : ''}
    </div>`;
  }).join('');
}

function pageShare() {
  const x = S.xfer;
  const off = !x.connected;
  return `
    <h1 class="page-title">${t('share_title')}</h1>
    <p class="page-sub">${t('share_sub')}</p>
    ${off ? `<div class="tip" style="margin:0 0 18px">${icon('phone')}<div>${t('share_need_phone')}</div></div>` : ''}
    <div class="grid halves">
      <div class="card">
        <h3>${icon('message')} ${t('text_links')}</h3>
        <textarea id="shareText" rows="3" placeholder="${esc(t('text_ph'))}" ${off ? 'disabled' : ''}></textarea>
        <div class="row" style="justify-content:flex-end;margin:10px 0 16px">
          <span class="muted small">Ctrl + Enter</span>
          <button class="btn primary" id="sendText" ${off ? 'disabled' : ''}>${icon('send', 16)} ${t('send')}</button>
        </div>
        <div id="msgList" class="msg-list">${messagesHtml()}</div>
      </div>
      <div class="grid" style="align-content:start">
        <div class="card">
          <h3>${icon('upload')} ${t('files_folders')}</h3>
          <div class="dropzone ${S.dragging ? 'over' : ''} ${off ? 'off' : ''}" id="dropzone">
            ${icon('upload', 32)}
            <b>${t('drop_here')}</b>
            <span class="muted small">${t('or')}</span>
            <div class="row" style="justify-content:center">
              <button class="btn primary" data-pick="files" ${off ? 'disabled' : ''}>${icon('file', 16)} ${t('send_files')}</button>
              <button class="btn" data-pick="folder" ${off ? 'disabled' : ''}>${icon('folder', 16)} ${t('send_folder')}</button>
            </div>
          </div>
          <div class="muted small" style="margin-top:14px">${t('save_to')}</div>
          <div class="recv">
            <div class="code recv-path" title="${esc(x.receive_dir)}">${icon('folder', 14)}<span class="ellipsis">${esc(x.receive_dir)}</span></div>
            <div class="recv-btns">
              <button class="btn sm" id="openRecv">${icon('external', 14)} ${t('open_folder')}</button>
              <button class="btn sm" id="changeRecv">${icon('settings', 14)} ${t('change')}</button>
            </div>
          </div>
        </div>
        <div class="card">
          <div class="row between"><h3 style="margin:0">${icon('activity')} ${t('transfers')}</h3>
            ${x.items.length ? `<button class="btn sm" id="clearXfers">${icon('trash', 14)} ${t('clear')}</button>` : ''}</div>
          <div id="xferList" style="margin-top:12px">${transfersHtml()}</div>
        </div>
      </div>
    </div>`;
}

function errText(e) {
  const k = String(e);
  return STRINGS.en[k] ? t(k) : k;
}

async function sendText() {
  const ta = $('#shareText');
  if (!ta || !ta.value.trim()) return;
  try {
    await invoke('send_text', { text: ta.value });
    ta.value = '';
  } catch (e) { toast(errText(e)); }
}

async function sendPaths(paths) {
  if (!paths || !paths.length) return;
  try { await invoke('send_paths', { paths }); } catch (e) { toast(errText(e)); }
}

function bindShare(root) {
  const ta = root.querySelector('#shareText');
  if (ta) ta.onkeydown = (e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); sendText(); } };
  const st = root.querySelector('#sendText');
  if (st) st.onclick = sendText;
  bindShareLists(root);
  root.querySelectorAll('[data-pick]').forEach((b) => (b.onclick = async () => {
    try { await invoke('pick_and_send', { kind: b.dataset.pick }); } catch (e) { toast(errText(e)); }
  }));
  const or = root.querySelector('#openRecv');
  if (or) or.onclick = () => invoke('open_received', { path: null }).catch((e) => toast(String(e)));
  const cr = root.querySelector('#changeRecv');
  if (cr) cr.onclick = async () => { S.xfer.receive_dir = await invoke('choose_receive_dir'); render(); };
  const cl = root.querySelector('#clearXfers');
  if (cl) cl.onclick = async () => { await invoke('clear_transfers'); await loadXfer(); render(); };
}

function bindShareLists(root) {
  root.querySelectorAll('[data-copy-msg]').forEach((b) => (b.onclick = () => copy(S.xfer.messages[Number(b.dataset.copyMsg)].text)));
  root.querySelectorAll('[data-open-link]').forEach((b) => (b.onclick = () => invoke('open_link', { url: b.dataset.openLink }).catch((e) => toast(String(e)))));
  root.querySelectorAll('[data-link]').forEach((a) => (a.onclick = (e) => { e.preventDefault(); invoke('open_link', { url: a.dataset.link }).catch(() => {}); }));
  root.querySelectorAll('[data-cancel]').forEach((b) => (b.onclick = () => invoke('cancel_transfer', { id: b.dataset.cancel })));
  root.querySelectorAll('[data-reveal]').forEach((b) => (b.onclick = () => invoke('open_received', { path: b.dataset.reveal }).catch((e) => toast(String(e)))));
}

async function loadXfer() {
  try { S.xfer = await invoke('transfer_state'); } catch { /* ignore */ }
}

let xferPaint = 0;
function onTransfer(ev) {
  const p = ev.payload || {};
  if (p.kind === 'link') {
    S.xfer.connected = p.connected;
    if (S.page === 'share') render();
    return;
  }
  if (p.kind === 'message') {
    S.xfer.messages.unshift(p.message);
    S.xfer.messages = S.xfer.messages.slice(0, 60);
    if (p.message.dir === 'in') {
      toast(`${t('got_text')} ${p.message.text.slice(0, 80)}`);
      if (S.page !== 'share') { S.unread += 1; renderSidebar(); }
    }
    const ml = $('#msgList');
    if (ml) { ml.innerHTML = messagesHtml(); bindShareLists(ml); }
    return;
  }
  if (p.kind === 'item') {
    const it = p.item;
    const i = S.xfer.items.findIndex((x) => x.id === it.id);
    if (i >= 0) S.xfer.items[i] = it; else S.xfer.items.unshift(it);
    if (it.dir === 'in' && i < 0 && S.page !== 'share') { S.unread += 1; renderSidebar(); }
    // Repaint the list at most ~8 times a second
    if (!xferPaint) xferPaint = setTimeout(() => {
      xferPaint = 0;
      const xl = $('#xferList');
      if (xl) { xl.innerHTML = transfersHtml(); bindShareLists(xl); }
    }, 120);
  }
}

/* ---------- Onboarding ---------- */

function renderOnboarding() {
  const st = S.state;
  const steps = 4;
  const i = S.onboardStep;
  if (i === 3 && st.session) {
    // connected: finish automatically
    finishOnboarding();
    return;
  }
  const prog = Array.from({ length: steps }, (_, k) => `<i class="${k <= i ? 'done' : ''}"></i>`).join('');
  let body = '';
  if (i === 0) {
    body = `
      <img class="hero-logo" src="logo.png" alt="">
      <h1>${t('ob_welcome')}</h1>
      <p class="lead">${t('ob_welcome_sub')}</p>
      <div class="features">
        <div class="feature"><div class="tile-ic">${icon('video')}</div><b>${t('ob_feat_cam')}</b><span>${t('ob_feat_cam_sub')}</span></div>
        <div class="feature"><div class="tile-ic">${icon('mic')}</div><b>${t('ob_feat_mic')}</b><span>${t('ob_feat_mic_sub')}</span></div>
        <div class="feature"><div class="tile-ic">${icon('speaker')}</div><b>${t('ob_feat_spk')}</b><span>${t('ob_feat_spk_sub')}</span></div>
      </div>
      <div class="row" style="margin-top:18px">${icon('globe', 16)}
        <select id="obLang" style="width:auto"><option value="en" ${LANG === 'en' ? 'selected' : ''}>English</option><option value="bn" ${LANG === 'bn' ? 'selected' : ''}>বাংলা</option></select></div>`;
  } else if (i === 1) {
    body = `
      <div class="ob-step-label">Step 1 / 3</div>
      <h1>${t('ob_app')}</h1>
      <p class="lead">${t('ob_app_sub')}</p>
      <div class="row">
        <button class="btn primary" data-url="${PLAY_URL}">${icon('play', 16)} ${t('play_store')}</button>
        <button class="btn" data-url="${S.state.site_url}">${icon('download', 16)} ${t('download_page')}</button>
      </div>`;
  } else if (i === 2) {
    body = `
      <div class="ob-step-label">Step 2 / 3</div>
      <h1>${t('ob_drivers')}</h1>
      <p class="lead">${t('ob_drivers_sub')}</p>
      ${pageSetup().replace(/<h1[\s\S]*?<\/p>/, '')}
      <p class="muted small">${t('later')}</p>`;
  } else {
    body = `
      <div class="ob-step-label">Step 3 / 3</div>
      <h1>${t('ob_connect')}</h1>
      <p class="lead">${t('ob_connect_sub')}</p>
      ${connectCard(true)}`;
  }
  $('#onboard').classList.remove('hidden');
  $('#onboard').innerHTML = `
    <div class="ob-card">
      <div class="ob-progress">${prog}</div>
      ${body}
      <div class="ob-actions">
        <button class="btn" id="obBack" ${i === 0 ? 'style="visibility:hidden"' : ''}>${icon('chevronLeft', 16)} ${t('back')}</button>
        <div class="row">
          <button class="btn" id="obSkip">${t('skip')}</button>
          <button class="btn primary" id="obNext">${i === 0 ? t('get_started') : i === steps - 1 ? t('finish') : t('next')} ${icon('chevronRight', 16)}</button>
        </div>
      </div>
    </div>`;
  $('#obBack').onclick = () => { S.onboardStep = Math.max(0, i - 1); render(); };
  $('#obSkip').onclick = finishOnboarding;
  $('#obNext').onclick = () => { if (i >= steps - 1) finishOnboarding(); else { S.onboardStep = i + 1; render(); } };
  const ol = $('#obLang');
  if (ol) ol.onchange = () => saveSettings({ language: ol.value }, true);
  bindCommon($('#onboard'));
}

function finishOnboarding() {
  S.onboardStep = 0;
  saveSettings({ onboarding_done: true }, true);
}

/* ---------- Events ---------- */

function bindCommon(root) {
  root.querySelectorAll('[data-url]').forEach((b) => (b.onclick = () => openUrl(b.dataset.url)));
  root.querySelectorAll('[data-copy]').forEach((b) => (b.onclick = () => copy(b.dataset.copy)));
  const np = root.querySelector('#newPin');
  if (np) np.onclick = async () => { S.state = await invoke('regenerate_pin'); render(); };
  const sv = root.querySelector('#setupVcam');
  if (sv) sv.onclick = async () => {
    sv.disabled = true;
    try { toast(await invoke('setup_vcam')); } catch (e) { toast(String(e)); }
    await refresh();
  };
  const rc = root.querySelector('#recheck');
  if (rc) rc.onclick = refresh;
}

function bindPage() {
  const root = $('#main');
  bindCommon(root);
  if (S.page === 'share') bindShare(root);
  root.querySelectorAll('[data-setting]').forEach((el) => (el.onchange = () => saveSettings({ [el.dataset.setting]: el.checked }, true)));
  root.querySelectorAll('[data-ctl]').forEach((b) => (b.onclick = () => {
    const v = b.dataset.val;
    control(b.dataset.ctl, v === undefined ? null : v === 'true');
  }));
  root.querySelectorAll('[data-toggle]').forEach((b) => (b.onclick = () => saveSettings({ [b.dataset.toggle]: !S.state.settings[b.dataset.toggle] }, true)));
  root.querySelectorAll('[data-rot]').forEach((b) => (b.onclick = () => saveSettings({ rotation: Number(b.dataset.rot) }, true)));
  root.querySelectorAll('[data-rotate]').forEach((b) => (b.onclick = () => saveSettings({ rotation: (S.state.settings.rotation + 90) % 360 }, true)));
  root.querySelectorAll('[data-nav-go]').forEach((b) => (b.onclick = () => { S.page = b.dataset.navGo; render(); }));
  root.querySelectorAll('[data-fullscreen]').forEach((b) => (b.onclick = goFullscreen));
  const sw = $('#screenWin');
  if (sw) sw.onclick = () => invoke('open_screen_window').catch((e) => toast(String(e)));
  root.querySelectorAll('[data-forget]').forEach((b) => (b.onclick = async () => { S.state = await invoke('forget_device', { id: b.dataset.forget }); render(); }));
  root.querySelectorAll('[data-onboard-again]').forEach((b) => (b.onclick = () => saveSettings({ onboarding_done: false }, true)));
  const dc = $('#disconnect');
  if (dc) dc.onclick = () => invoke('disconnect');
  const z = $('#zoom');
  if (z) z.oninput = () => { $('#zoomv').textContent = `${Number(z.value).toFixed(1)}×`; control('zoom', Number(z.value)); };
  const ex = $('#exposure');
  if (ex) ex.oninput = () => { $('#expv').textContent = ex.value; control('exposure', Number(ex.value)); };
  const sm = $('#spkMode');
  if (sm) sm.onchange = () => saveSettings({ speaker_mirror: sm.value === 'mirror' }, true);
  const lang = $('#lang');
  if (lang) lang.onchange = () => saveSettings({ language: lang.value }, true);
  const sn = $('#saveName');
  if (sn) sn.onclick = () => saveSettings({ pc_name: $('#pcName').value.trim() || S.state.pc_name });
  // Tap on preview = focus at point
  const pv = $('#pv');
  if (pv) pv.onclick = (e) => {
    const r = pv.getBoundingClientRect();
    control('focus_at', { x: (e.clientX - r.left) / r.width, y: (e.clientY - r.top) / r.height });
  };
}

async function pollStats() {
  try {
    const s = await invoke('get_stats');
    if (S.lastStats) {
      const dt = 1; // polled every second
      S.fps = Math.max(0, (s.frames - S.lastStats.frames) / dt);
      S.kbps = Math.max(0, ((s.bytes - S.lastStats.bytes) * 8) / 1000 / dt);
    }
    S.lastStats = s;
    S.stats = s;
    if (S.state && S.state.session && (S.page === 'home' || S.page === 'camera')) {
      const el = document.querySelector('.stats');
      if (el) el.outerHTML = statsRow();
    }
  } catch { /* ignore */ }
}

async function main() {
  await loadXfer();
  await refresh();
  listen('transfer', onTransfer);
  // Drag files/folders from Explorer / Files onto the window
  listen('tauri://drag-enter', () => { S.dragging = true; const d = $('#dropzone'); if (d) d.classList.add('over'); });
  listen('tauri://drag-leave', () => { S.dragging = false; const d = $('#dropzone'); if (d) d.classList.remove('over'); });
  listen('tauri://drag-drop', (e) => {
    S.dragging = false;
    const paths = (e.payload && e.payload.paths) || [];
    if (!paths.length) return;
    if (S.page !== 'share') { S.page = 'share'; S.unread = 0; render(); }
    const d = $('#dropzone'); if (d) d.classList.remove('over');
    sendPaths(paths);
  });
  listen('session', async (e) => {
    const was = S.state && S.state.session;
    await refresh();
    if (e.payload && !was) toast(`${e.payload.device_name} ${t('toast_connected')}`);
    if (!e.payload && was) { toast(t('toast_disconnected')); S.preview = null; S.phone = null; render(); }
  });
  listen('settings_changed', refresh);
  listen('vcam_changed', refresh);
  listen('toast', (e) => toast(e.payload));
  listen('phone_status', (e) => {
    const prev = S.phone;
    S.phone = e.payload;
    // Re-render controls only when something visible changed (avoid breaking slider drags)
    if (!prev || prev.torch !== S.phone.torch || prev.zoom_max !== S.phone.zoom_max || prev.facing !== S.phone.facing) render();
  });
  listen('screen_preview', (e) => {
    const first = !S.screenPreview;
    S.screenPreview = e.payload;
    const img = $('#spv');
    if (img) img.src = e.payload;
    else if (first && S.page === 'screen') render();
  });
  listen('preview', (e) => {
    const first = !S.preview;
    S.preview = e.payload;
    const img = $('#pv');
    if (img) img.src = e.payload;
    else if (first) render();
  });
  setInterval(pollStats, 1000);
  // Refresh IPs / driver status occasionally
  setInterval(() => { if (S.state && !S.state.session && (S.page === 'home' || S.page === 'setup')) refresh(); }, 15000);
}

main();
