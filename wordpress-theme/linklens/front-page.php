<?php
/**
 * LinkLens landing page.
 */
get_header();
$play = linklens_play_url();
$soon = linklens_sharing_soon_badge();
?>
<main id="top">

<!-- ============ HERO ============ -->
<section class="hero">
	<div class="wrap hero-in">
		<div class="hero-copy">
			<p class="kicker"><span class="tally" aria-hidden="true"></span> For Windows 10/11 &amp; Linux</p>
			<h1>The best camera you own is already in your&nbsp;<em>pocket.</em></h1>
			<p class="lede">LinkLens turns your Android phone into a sharp webcam, a clean microphone and a spare speaker for your computer. Over Wi-Fi or a USB cable, with up to 4K at 60&nbsp;fps. It shows up in OBS, Zoom, Meet, Teams and Discord like any other camera, and <?php echo linklens_sharing_live() ? 'it shares' : 'soon it will share'; ?> your phone screen (with its sound) and moves files and links between your phone and PC too.</p>
			<div class="cta-row">
				<a class="btn" href="#download" data-primary>Download free</a>
				<a class="link-arrow" href="#how">See how it works</a>
			</div>
			<p class="small muted" data-version-line>Free. Phone app has ads, the computer apps don’t.</p>
		</div>

		<figure class="hero-art" aria-label="A phone on a small tripod streaming its camera to a laptop">
			<svg viewBox="0 0 560 470" class="sketch" role="img" aria-hidden="true">
				<defs>
					<filter id="wob"><feTurbulence type="fractalNoise" baseFrequency="0.02" numOctaves="2" seed="3"/><feDisplacementMap in="SourceGraphic" scale="2.2"/></filter>
					<pattern id="hatch" width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(35)"><line x1="0" y1="0" x2="0" y2="7" stroke="#15133a" stroke-width="1.2" opacity=".35"/></pattern>
				</defs>
				<g filter="url(#wob)" fill="none" stroke="#15133a" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">
					<!-- laptop -->
					<path d="M190 120 h330 a12 12 0 0 1 12 12 v196 h-354 v-196 a12 12 0 0 1 12 -12z" fill="#fcfcff"/>
					<rect x="200" y="132" width="320" height="184" rx="4" fill="#1e1b4b"/>
					<path d="M150 328 h420 l-16 26 h-388z" fill="#e0e7ff"/>
					<path d="M330 336 h60" />
					<!-- on-screen preview: a person -->
					<g stroke="#eef2ff" stroke-width="2.2">
						<circle cx="360" cy="208" r="30" fill="#4f46e5" stroke="none" opacity=".9"/>
						<path d="M300 316 c4 -50 34 -66 60 -66 s56 16 60 66" fill="#312e81" stroke="none"/>
						<circle cx="360" cy="206" r="26" fill="#c7d2fe" stroke="none"/>
						<path d="M336 196 c6 -22 40 -26 50 -4" fill="none" stroke="#1e1b4b" stroke-width="7"/>
					</g>
					<!-- REC badge -->
					<g stroke="none"><rect x="212" y="142" width="54" height="20" rx="10" fill="#4f46e5"/><circle cx="224" cy="152" r="4" fill="#fff"/><text x="232" y="157" font-family="JetBrains Mono, monospace" font-size="11" fill="#fff">LIVE</text></g>
					<text x="508" y="156" text-anchor="end" font-family="JetBrains Mono, monospace" font-size="11" fill="#eef2ff" stroke="none">2160p · 60</text>
					<!-- tripod + phone -->
					<path d="M84 318 l-34 104 M84 318 l34 104 M84 318 v108" />
					<rect x="66" y="300" width="36" height="20" rx="4" fill="#e0e7ff"/>
					<rect x="34" y="150" width="100" height="160" rx="16" fill="#fcfcff" transform="rotate(-4 84 230)"/>
					<rect x="44" y="164" width="80" height="132" rx="8" fill="url(#hatch)" transform="rotate(-4 84 230)"/>
					<circle cx="84" cy="196" r="14" fill="#1e1b4b" transform="rotate(-4 84 230)"/>
					<circle cx="84" cy="196" r="7" fill="#22d3ee" stroke="none"/><circle cx="80" cy="192" r="3" fill="#ffffff" stroke="none"/>
					<!-- signal -->
					<path d="M144 206 q22 -6 40 6" stroke-dasharray="2 9" stroke-width="3"/>
					<path d="M146 224 q30 -10 52 10" stroke-dasharray="2 9" stroke-width="3"/>
				</g>
				<!-- handwritten notes -->
				<g class="notes" fill="none" stroke="#4f46e5" stroke-width="2.2" stroke-linecap="round">
					<path d="M60 108 c-6 18 0 30 14 38" /><path d="M66 140 l9 7 l-2 -11" />
					<path d="M470 410 c-20 -10 -40 -34 -48 -54" /><path d="M418 364 l3 -10 l7 8" />
				</g>
				<text x="18" y="96" class="hand-svg">your old phone</text>
				<text x="380" y="438" class="hand-svg">shows up as a webcam</text>
				<text x="196" y="96" class="hand-svg small-hand">no app accounts, no cloud</text>
			</svg>
		</figure>
	</div>
	<div class="wrap works-with">
		<span class="muted">Works with</span>
		<span>OBS Studio</span><span>Zoom</span><span>Google Meet</span><span>Microsoft Teams</span><span>Discord</span><span>Streamlabs</span><span>Chrome &amp; Firefox</span>
	</div>
</section>

<!-- ============ THREE THINGS ============ -->
<section class="three" id="features">
	<div class="wrap">
		<h2 class="section-title">One app, <em>three</em> jobs.</h2>
		<div class="three-grid">
			<article>
				<span class="num">01</span>
				<h3>Webcam</h3>
				<p>Use the main or front camera at 480p up to 4K, 30 or 60 fps. Hardware H.264 keeps the phone cool and the picture smooth. Your computer sees it as <code>LinkLens Virtual Camera</code>.</p>
				<ul class="ticks"><li>Front / back camera switch</li><li>Tap to focus, exposure lock, flash</li><li>Mirror and rotate</li></ul>
			</article>
			<article>
				<span class="num">02</span>
				<h3>Microphone</h3>
				<p>Phone mics are tuned for voice and they sit closer to you than your laptop’s. Audio goes over as clean 48&nbsp;kHz PCM and appears as <code>LinkLens Virtual Mic</code>.</p>
				<ul class="ticks"><li>Use it with or without video</li><li>Mute from the phone or the PC</li></ul>
			</article>
			<article>
				<span class="num">03</span>
				<h3>Speaker</h3>
				<p>Desk speakers broken, or headphones across the room? Send your computer’s sound to the phone and listen there. On Linux you can also pick <code>LinkLens Phone Speaker</code> as a separate output device.</p>
				<ul class="ticks"><li>Mirrors whatever your PC is playing</li><li>Volume on the phone</li></ul>
			</article>
		</div>
	</div>
</section>

<!-- ============ SHARE ============ -->
<section class="share" id="share">
	<div class="wrap">
		<div class="share-head">
			<h2 class="section-title">Your <em>screen</em>, your files, your links.</h2>
			<?php echo $soon; // phpcs:ignore WordPress.Security.EscapeOutput -- static markup ?>
		</div>
		<div class="share-grid">
			<article>
				<span class="num">04</span>
				<h3>File transfer</h3>
				<p>Send photos, videos, ZIPs, PDFs or any other file from your phone to your PC, or the other way round. Whole folders too, with their structure kept. There’s no file size limit and no cloud upload: files go straight over your Wi-Fi or USB cable.</p>
				<ul class="ticks"><li>Any file type, any size</li><li>Folders, not just single files</li><li>Phone → PC and PC → phone</li></ul>
			</article>
			<article>
				<span class="num">05</span>
				<h3>Text &amp; links</h3>
				<p>Found a link on your phone you want to open on the PC? Copied an address on the PC you need on your phone? Send a link or a bit of text across in one tap, instead of emailing it to yourself.</p>
				<ul class="ticks"><li>Links open in one click on the other side</li><li>Works both ways</li></ul>
			</article>
			<article>
				<span class="num">06</span>
				<h3>Screen share</h3>
				<p>Show your phone screen on the PC, like a mirror, and pick it in OBS as <code>LinkLens Virtual Camera</code> to record or stream app demos, mobile games and tutorials. On Android&nbsp;10 and newer the phone’s own sound comes along too, mixed into <code>LinkLens Virtual Mic</code>.</p>
				<ul class="ticks"><li>Up to 1440p, 30 or 60 fps</li><li>Turns with the phone</li><li>Phone sound on Android 10+</li></ul>
			</article>
		</div>
	</div>
</section>

<!-- ============ HOW ============ -->
<section class="how" id="how">
	<div class="wrap how-in">
		<div class="how-side">
			<h2 class="section-title">Set up in about<br>two minutes.</h2>
			<p class="muted">No account, no sign-in, no cloud relay. Your video goes straight from the phone to your computer and nowhere else.</p>
			<p class="hand note">Tip: USB gives the lowest delay.</p>
		</div>
		<ol class="steps">
			<li>
				<h3>Install both apps</h3>
				<p>The desktop app on your Windows or Linux computer, the Android app on your phone.</p>
			</li>
			<li>
				<h3>Scan the code</h3>
				<p>Open LinkLens on the computer and scan the QR code with the phone. Phones on the same Wi-Fi also show up in a list, and you can type the IP or plug in a USB cable.</p>
			</li>
			<li>
				<h3>Pick it in your app</h3>
				<p>In OBS add a <em>Video Capture Device</em>, in Zoom or Meet open camera settings, and choose <strong>LinkLens Virtual Camera</strong>. Done.</p>
			</li>
		</ol>
	</div>
</section>

<!-- ============ SPECS ============ -->
<section class="specs" id="specs">
	<div class="wrap">
		<h2 class="section-title">The details.</h2>
		<div class="spec-wrap">
			<table class="spec">
				<tbody>
					<tr><th>Resolution</th><td>480p, 720p, 1080p, 4K (2160p) <span class="pill">1080p &amp; 4K unlock after a short ad</span></td></tr>
					<tr><th>Frame rate</th><td>30 fps, 60 fps <span class="pill">60 fps unlocks the same way</span></td></tr>
					<tr><th>Video</th><td>H.264, hardware encoded on the phone</td></tr>
					<tr><th>Audio</th><td>48 kHz PCM, both directions</td></tr>
					<tr><th>Sharing</th><td>Files and whole folders of any type and size, plus text and links, in both directions <?php echo $soon; // phpcs:ignore ?></td></tr>
					<tr><th>Screen share</th><td>Phone screen as a camera source, with phone sound on Android 10+ <?php echo $soon; // phpcs:ignore ?></td></tr>
					<tr><th>Connection</th><td>Wi-Fi, phone hotspot, or USB (adb)</td></tr>
					<tr><th>Security</th><td>6-digit PIN pairing; nothing leaves your local network</td></tr>
					<tr><th>Phone</th><td>Android 8.0 or newer</td></tr>
					<tr><th>Computer</th><td>Windows 10 / 11 (64-bit) · Linux x86_64 (Ubuntu, Debian, Mint, Fedora and others via AppImage)</td></tr>
				</tbody>
			</table>
			<aside class="ad-note">
				<p class="hand">About the ads</p>
				<p>LinkLens is free. The phone app shows a small banner, and one short video when you want 1080p, 4K or 60&nbsp;fps for that session. We never put a full-screen ad in the middle of your stream. The Windows and Linux apps have no ads at all.</p>
			</aside>
		</div>
	</div>
</section>

<!-- ============ DOWNLOAD ============ -->
<section class="download" id="download">
	<div class="wrap">
		<h2 class="section-title">Get LinkLens.</h2>
		<p class="muted dl-sub">You need two pieces: the phone app and the computer app. <span data-version></span></p>
		<?php $dl_count = linklens_dl_display(); if ( '' !== $dl_count ) : ?>
			<p class="dl-count"><strong data-dl-count><?php echo esc_html( $dl_count ); ?></strong> downloads for Windows &amp; Linux</p>
		<?php endif; ?>
		<div class="dl-grid">
			<div class="dl" data-os="android">
				<h3>Android</h3>
				<p class="muted small">Phone or tablet, Android 8.0+</p>
				<?php if ( $play ) : ?>
					<a class="btn btn-block" href="<?php echo esc_url( $play ); ?>" rel="noopener">Get it on Google Play</a>
				<?php else : ?>
					<span class="btn btn-block btn-disabled" aria-disabled="true">Google Play: coming soon</span>
				<?php endif; ?>
				<a class="alt" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-android.apk' ) ); ?>">or download the APK directly</a>
			</div>
			<div class="dl" data-os="windows">
				<h3>Windows</h3>
				<p class="muted small">Windows 10 and 11, 64-bit</p>
				<a class="btn btn-block" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-Setup.exe' ) ); ?>">Download for Windows <span class="ext">.exe</span></a>
				<span class="alt muted">For the microphone, also install the free <a href="https://vb-audio.com/Cable/" rel="noopener">VB-CABLE</a> driver.</span>
			</div>
			<div class="dl" data-os="linux">
				<h3>Linux</h3>
				<p class="muted small">x86_64 · PipeWire or PulseAudio</p>
				<a class="btn btn-block" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-amd64.deb' ) ); ?>">Ubuntu / Debian <span class="ext">.deb</span></a>
				<a class="btn btn-block btn-ghost" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-x86_64.AppImage' ) ); ?>">Any distro <span class="ext">.AppImage</span></a>
				<span class="alt muted">The camera uses <code>v4l2loopback</code>; the app helps you set it up.</span>
			</div>
		</div>
		<p class="small muted checks"><a href="<?php echo esc_url( linklens_releases_url() ); ?>" rel="noopener">Release notes &amp; older versions</a></p>
	</div>
</section>

<!-- ============ FAQ ============ -->
<section class="faq" id="faq">
	<div class="wrap faq-in">
		<h2 class="section-title">Questions<br>people ask.</h2>
		<div class="qa">
			<?php foreach ( linklens_faq() as $i => $f ) : ?>
			<details<?php echo 0 === $i ? ' open' : ''; ?>>
				<summary><?php echo esc_html( $f['q'] ); ?></summary>
				<p><?php echo wp_kses_post( $f['a'] ); ?></p>
			</details>
			<?php endforeach; ?>
		</div>
	</div>
</section>

<section class="closer">
	<div class="wrap closer-in">
		<p class="closer-line">Put that phone in the drawer<br>to <em>work.</em></p>
		<a class="btn btn-light" href="#download">Download LinkLens</a>
	</div>
</section>

</main>
<?php get_footer();
