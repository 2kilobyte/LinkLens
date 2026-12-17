// LinkLens website: language toggle + live download links from the latest GitHub Release.
(function () {
  const meta = document.querySelector('meta[name="github-repo"]');
  let repo = meta ? meta.content : '';
  if (!repo || repo.startsWith('__')) {
    // Fallback: infer from <owner>.github.io/<repo>/
    const owner = location.hostname.split('.')[0];
    const name = location.pathname.split('/').filter(Boolean)[0];
    repo = owner && name ? `${owner}/${name}` : '';
  }
  const releases = repo ? `https://github.com/${repo}/releases` : '#';
  document.getElementById('all-releases').href = releases;
  document.getElementById('gh-link').href = repo ? `https://github.com/${repo}` : '#';
  document.getElementById('year').textContent = new Date().getFullYear();

  // Default links point at /releases/latest/download/<name> (works without the API).
  document.querySelectorAll('[data-asset]').forEach((a) => {
    a.href = repo ? `https://github.com/${repo}/releases/latest/download/${a.dataset.asset}` : releases;
  });

  // Primary button: pick the right file for this OS.
  const ua = navigator.userAgent;
  const primary = document.getElementById('primary-dl');
  const label = primary.querySelector('span');
  let pick = null;
  if (/Android/i.test(ua)) pick = ['https://play.google.com/store/apps/details?id=app.linklens.android', 'Android'];
  else if (/Windows/i.test(ua)) pick = ['LinkLens-Setup.exe', 'Windows'];
  else if (/Linux/i.test(ua)) pick = ['LinkLens-linux-amd64.deb', 'Linux'];
  if (pick) {
    primary.href = pick[0].startsWith('http') ? pick[0] : (repo ? `https://github.com/${repo}/releases/latest/download/${pick[0]}` : '#download');
    primary.dataset.os = pick[1];
  }

  if (repo) {
    fetch(`https://api.github.com/repos/${repo}/releases/latest`)
      .then((r) => (r.ok ? r.json() : null))
      .then((rel) => {
        if (!rel) return;
        const line = document.getElementById('version-line');
        line.textContent = `${rel.tag_name} · ${new Date(rel.published_at).toLocaleDateString()}`;
      })
      .catch(() => {});
  }

  // ---- i18n ----
  const BN = {
    nav_features: 'ফিচার', nav_how: 'কীভাবে কাজ করে', nav_obs: 'OBS গাইড', nav_faq: 'প্রশ্নোত্তর',
    pill: 'ফ্রি · অ্যাকাউন্ট লাগে না · ওয়াটারমার্ক নেই',
    hero_title: 'আপনার ফোনই সবচেয়ে ভালো ওয়েবক্যাম।',
    hero_sub: 'LinkLens আপনার Android ফোনকে Windows ও Linux পিসির ওয়্যারলেস HD ও 4K ওয়েবক্যাম, মাইক্রোফোন ও স্পিকার বানিয়ে দেয়। OBS, Zoom, Google Meet, Teams ও Discord-এ কাজ করে।',
    download: 'ডাউনলোড', see_how: 'কীভাবে কাজ করে দেখুন',
    features_title: 'লাইভে যেতে যা যা লাগে',
    f1: 'HD ও 4K ওয়েবক্যাম', f1d: 'হার্ডওয়্যার H.264 এনকোডিংয়ে 720p, 1080p ও 4K, স্মুথ 30 বা 60 FPS।',
    f2: 'OBS-এর জন্য প্রস্তুত', f2d: 'OBS, Zoom, Meet, Teams ও Discord-এ "LinkLens Virtual Camera" হিসেবে দেখা যায়।',
    f3: 'ওয়্যারলেস মাইক্রোফোন', f3d: 'ভিডিওর সাথে সিঙ্ক করা কম-লেটেন্সি অডিও, মিউট, ভলিউম ও নয়েজ সাপ্রেশন।',
    f4: 'ফোন স্পিকার হিসেবে', f4d: 'পিসির সাউন্ড ফোনে বা ফোনে লাগানো হেডফোনে শুনুন।',
    f5: 'স্ক্যান করে কানেক্ট', f5d: 'QR কোড স্ক্যান করুন বা লিস্ট থেকে পিসি বেছে নিন। Wi-Fi, হটস্পট বা USB।',
    f6: 'প্রাইভেসি আগে', f6d: 'ভিডিও ও অডিও সরাসরি আপনার নিজের নেটওয়ার্কে ফোন থেকে পিসিতে যায়। কিছুই আপলোড হয় না।',
    dl_title: 'LinkLens ডাউনলোড করুন', dl_sub: 'পিসিতে ডেস্কটপ অ্যাপ আর Android ফোনে ফোন অ্যাপ ইনস্টল করুন।',
    win_note: 'LinkLens Virtual Camera ড্রাইভারসহ।', dl_exe: '.exe ডাউনলোড',
    linux_note: 'Ubuntu, Debian, Fedora, Arch… v4l2loopback ও PipeWire ব্যবহার করে।', android_note: 'Android 8.0 বা নতুন।',
    all_releases: 'সব ভার্সন ও চেকসাম',
    how_title: '৩ ধাপে রেডি',
    s1: 'দুটো অ্যাপ ইনস্টল করুন', s1d: 'পিসিতে ডেস্কটপ অ্যাপ, ফোনে LinkLens। দুটোকে একই Wi-Fi বা ফোনের হটস্পটে রাখুন।',
    s2: 'QR কোড স্ক্যান করুন', s2d: 'পিসি অ্যাপ খুলুন, ফোনে "Scan QR" চাপুন। অথবা লিস্ট থেকে পিসি বেছে PIN দিন।',
    s3: 'Start চাপুন', s3d: 'Webcam, Mic বা Speaker বেছে Start চাপুন। এখন সব অ্যাপে আপনার ফোন দেখা যাবে।',
    obs_title: 'OBS Studio-তে ব্যবহার', obs_cam: 'ক্যামেরা যোগ করুন',
    obs_c1: '<b>Sources</b>-এ <b>+</b> চেপে <b>Video Capture Device</b> বেছে নিন।',
    obs_c2: '<b>LinkLens Virtual Camera</b> বেছে OK চাপুন।',
    obs_c3: 'সবচেয়ে স্মুথ ছবির জন্য Resolution/FPS Type "Custom" করে ফোনের সাথে মেলান (যেমন 1920×1080, 60 FPS)।',
    obs_mic: 'মাইক্রোফোন যোগ করুন', obs_m1: '<b>Sources</b>-এ <b>+</b> চেপে <b>Audio Input Capture</b> বেছে নিন।',
    obs_m2: 'Linux: <b>LinkLens Virtual Mic</b>। Windows: <b>CABLE Output (VB-Audio Virtual Cable)</b>।',
    faq_title: 'প্রশ্নোত্তর',
    q1: 'LinkLens কি সত্যিই ফ্রি?', a1: 'হ্যাঁ। LinkLens ফ্রি, ফোন অ্যাপের বিজ্ঞাপন দিয়ে চলে। 720p 30 FPS সবসময় ফ্রি; ছোট একটা ভিডিও বিজ্ঞাপন দেখলে ২ ঘণ্টার জন্য 1080p, 4K ও 60 FPS আনলক হয়। লাইভ চলাকালীন কখনো বিজ্ঞাপন আসে না।',
    q2: 'Windows-এ VB-CABLE কেন লাগে?', a2: 'Windows-এ নতুন মাইক্রোফোন শুধু সাইন করা অডিও ড্রাইভার দিয়েই যোগ করা যায়। ফ্রি VB-CABLE সেই মাইক দেয়, আর LinkLens ফোনের অডিও সেখানে পাঠায়। ক্যামেরা ড্রাইভার LinkLens-এর সাথেই আছে।',
    q3: 'Linux-এ ক্যামেরা দেখা যাচ্ছে না।', a3: 'v4l2loopback ইনস্টল করুন (sudo apt install v4l2loopback-dkms), তারপর LinkLens → Setup → "Set up virtual camera" চাপুন।',
    q4: 'সবচেয়ে স্মুথ ভিডিও কীভাবে পাব?', a4: '5 GHz Wi-Fi বা USB ক্যাবল ব্যবহার করুন, ফোন চার্জে রাখুন, দুর্বল নেটওয়ার্কে 30 FPS দিন। USB-তে লেটেন্সি সবচেয়ে কম।',
    q5: 'ফোনের সামনের ক্যামেরা কি ব্যবহার করা যাবে?', a5: 'হ্যাঁ। ফোন বা পিসি অ্যাপ থেকে সামনের ও পেছনের ক্যামেরা বদলাতে পারবেন। জুম, ফ্ল্যাশলাইট, ফোকাস ও ব্রাইটনেসও পিসি থেকে নিয়ন্ত্রণ করা যায়।',
    privacy: 'প্রাইভেসি পলিসি',
  };
  const EN = {};
  document.querySelectorAll('[data-i18n]').forEach((el) => { EN[el.dataset.i18n] = el.innerHTML; });
  const btn = document.getElementById('lang');
  function apply(lang) {
    const dict = lang === 'bn' ? BN : EN;
    document.documentElement.lang = lang;
    document.querySelectorAll('[data-i18n]').forEach((el) => {
      const v = dict[el.dataset.i18n];
      if (v) el.innerHTML = v;
    });
    btn.textContent = lang === 'bn' ? 'English' : 'বাংলা';
    localStorage.setItem('lang', lang);
  }
  let lang = localStorage.getItem('lang') || ((navigator.language || '').startsWith('bn') ? 'bn' : 'en');
  apply(lang);
  btn.onclick = () => { lang = lang === 'bn' ? 'en' : 'bn'; apply(lang); };
})();
