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
