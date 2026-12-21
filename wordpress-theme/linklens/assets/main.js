/* LinkLens landing page: highlight the visitor's OS and show the latest version and download count. */
(function () {
	var cfg = window.LINKLENS || {};

	var top = document.querySelector('.top');
	if (top) {
		var onScroll = function () { top.classList.toggle('scrolled', window.scrollY > 8); };
		window.addEventListener('scroll', onScroll, { passive: true });
		onScroll();
	}

	var ua = navigator.userAgent || '';
	var os = /Android/i.test(ua) ? 'android' : /Windows/i.test(ua) ? 'windows' : (/Linux|X11/i.test(ua) && !/CrOS/i.test(ua)) ? 'linux' : null;
	if (os) {
		var card = document.querySelector('.dl[data-os="' + os + '"]');
		if (card) card.classList.add('is-you');
		var primary = document.querySelector('[data-primary]');
		var label = { android: 'Download for Android', windows: 'Download for Windows', linux: 'Download for Linux' }[os];
		if (primary && label) primary.textContent = label;
	}

	// Install guide tabs (all panels stay visible without JavaScript)
	var tabs = document.querySelectorAll('.g-tabs [data-tab]');
	if (tabs.length) {
		document.documentElement.classList.add('js-tabs');
		var show = function (name) {
			tabs.forEach(function (t) { t.setAttribute('aria-selected', t.getAttribute('data-tab') === name ? 'true' : 'false'); });
			document.querySelectorAll('.g-panel[data-panel]').forEach(function (p) { p.hidden = p.getAttribute('data-panel') !== name; });
		};
		tabs.forEach(function (t) { t.addEventListener('click', function () { show(t.getAttribute('data-tab')); }); });
		show(os === 'linux' ? 'linux' : os === 'android' ? 'android' : 'windows');
	}

	// Gentle fade-in of blocks as they scroll into view
	if ('IntersectionObserver' in window && !(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches)) {
		var io = new IntersectionObserver(function (entries) {
			entries.forEach(function (e) { if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); } });
		}, { rootMargin: '0px 0px -8% 0px' });
		document.querySelectorAll('.section-title, .dl, .g-card, .g-update, .three-grid article, .qa details').forEach(function (el) {
			var r = el.getBoundingClientRect();
			if (r.top > window.innerHeight) { el.classList.add('rv'); io.observe(el); }
		});
	}

	// Copy buttons next to terminal commands
	document.querySelectorAll('[data-copy]').forEach(function (b) {
		b.addEventListener('click', function () {
			var text = b.getAttribute('data-copy');
			var done = function () { b.textContent = 'Copied'; b.classList.add('done'); setTimeout(function () { b.textContent = 'Copy'; b.classList.remove('done'); }, 1800); };
			if (navigator.clipboard && window.isSecureContext) { navigator.clipboard.writeText(text).then(done, function () {}); return; }
			var ta = document.createElement('textarea'); ta.value = text; ta.style.position = 'fixed'; ta.style.opacity = '0';
			document.body.appendChild(ta); ta.select();
			try { document.execCommand('copy'); done(); } catch (e) {}
			document.body.removeChild(ta);
		});
	});

	if (cfg.version) {
		var when = cfg.published ? new Date(cfg.published).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : '';
		var text = 'Latest version ' + cfg.version + (when ? ', released ' + when + '.' : '.');
		document.querySelectorAll('[data-version]').forEach(function (el) { el.textContent = text; });
	}

	// Live download count (only when the site owner turned it on)
	var countEl = document.querySelector('[data-dl-count]');
	if (cfg.dlLive && countEl && window.fetch) {
		var refresh = function () {
			fetch(cfg.dlLive, { cache: 'no-store' })
				.then(function (r) { return r.ok ? r.json() : null; })
				.then(function (d) { if (d && d.display) countEl.textContent = d.display; })
				.catch(function () {});
		};
		setInterval(function () { if (!document.hidden) refresh(); }, 30000);
	}
})();
