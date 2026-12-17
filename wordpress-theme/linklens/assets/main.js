/* LinkLens landing page: highlight the visitor's OS and show the latest version from GitHub. */
(function () {
	var cfg = window.LINKLENS || {};
	var repo = cfg.repo || '2kilobyte/LinkLens';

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

	if (!window.fetch) return;
	fetch('https://api.github.com/repos/' + repo + '/releases/latest', { headers: { Accept: 'application/vnd.github+json' } })
		.then(function (r) { return r.ok ? r.json() : null; })
		.then(function (rel) {
			if (!rel || !rel.tag_name) return;
			var when = rel.published_at ? new Date(rel.published_at).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : '';
			var text = 'Latest version ' + rel.tag_name.replace(/^v/, '') + (when ? ', released ' + when + '.' : '.');
			document.querySelectorAll('[data-version]').forEach(function (el) { el.textContent = text; });
		})
		.catch(function () {});
})();
