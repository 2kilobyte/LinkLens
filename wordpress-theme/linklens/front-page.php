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
		<ol class="g-steps">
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
		<p class="kicker"><span class="tally" aria-hidden="true"></span> Free download</p>
		<h2 class="section-title">Get LinkLens.</h2>
		<p class="muted dl-sub">You need two pieces: the phone app and the computer app. <span data-version></span></p>
		<?php $dl_count = linklens_dl_display(); if ( '' !== $dl_count ) : ?>
			<p class="dl-count"><strong data-dl-count><?php echo esc_html( $dl_count ); ?></strong> downloads for Windows &amp; Linux</p>
		<?php endif; ?>
		<div class="dl-grid">
			<div class="dl" data-os="android">
				<h3><svg class="os-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 10.5a6 6 0 0 1 12 0V12H6z" fill="currentColor"/><path d="M8 5.2 6.8 3.4M16 5.2l1.2-1.8" stroke="currentColor" stroke-width="1.6" stroke-linecap="round"/><circle cx="9.5" cy="8.6" r=".9" fill="#fff"/><circle cx="14.5" cy="8.6" r=".9" fill="#fff"/><rect x="6" y="13" width="12" height="7" rx="2" fill="currentColor"/></svg>Android</h3>
				<p class="muted small">Phone or tablet, Android 8.0+</p>
				<?php if ( $play ) : ?>
					<a class="btn btn-block" href="<?php echo esc_url( $play ); ?>" rel="noopener">Get it on Google Play</a>
				<?php else : ?>
					<span class="btn btn-block btn-disabled" aria-disabled="true">Google Play: coming soon</span>
				<?php endif; ?>
				<a class="alt" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-android.apk' ) ); ?>">or download the APK directly</a>
			</div>
			<div class="dl" data-os="windows">
				<h3><svg class="os-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M3 5.5 10.5 4.4v7.1H3zM11.7 4.2 21 3v8.5h-9.3zM3 12.7h7.5v7L3 18.6zM11.7 12.7H21V21l-9.3-1.3z" fill="currentColor"/></svg>Windows</h3>
				<p class="muted small">Windows 10 and 11, 64-bit</p>
				<a class="btn btn-block" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-Setup.exe' ) ); ?>">Download for Windows <span class="ext">.exe</span></a>
				<div class="winget-mini">
					<span class="small muted">or install from the terminal with winget<?php echo linklens_winget_live() ? '' : ' <span class="pill soon">Coming soon</span>'; ?></span>
					<?php linklens_cmd( 'winget install ' . LINKLENS_WINGET_ID ); ?>
				</div>
				<span class="alt muted">For the microphone, also install the free <a href="https://vb-audio.com/Cable/" rel="noopener">VB-CABLE</a> driver.</span>
			</div>
			<div class="dl" data-os="linux">
				<h3><svg class="os-ic" viewBox="0 0 24 24" aria-hidden="true"><rect x="2.5" y="4" width="19" height="16" rx="3" fill="currentColor"/><path d="m6.5 9 3 3-3 3M12 15.5h5" stroke="#fff" stroke-width="1.8" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>Linux</h3>
				<p class="muted small">x86_64 · PipeWire or PulseAudio</p>
				<a class="btn btn-block" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-amd64.deb' ) ); ?>">Ubuntu / Debian <span class="ext">.deb</span></a>
				<a class="btn btn-block btn-ghost" href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-x86_64.AppImage' ) ); ?>">Any distro <span class="ext">.AppImage</span></a>
				<span class="alt muted">The camera uses <code>v4l2loopback</code>; the app helps you set it up.</span>
			</div>
		</div>
		<p class="small muted checks"><a href="#install">Step-by-step install guide</a> · <a href="<?php echo esc_url( linklens_releases_url() ); ?>" rel="noopener">Release notes &amp; older versions</a></p>
	</div>
</section>

<!-- ============ INSTALL GUIDE ============ -->
<section class="install" id="install">
	<div class="wrap">
		<p class="kicker"><span class="tally" aria-hidden="true"></span> Install guide</p>
		<h2 class="section-title">How to install.</h2>
		<p class="muted dl-sub">Pick your computer below and follow the steps. It takes about two minutes.</p>
		<div class="g-tabs" role="tablist" aria-label="Choose your system">
			<button type="button" role="tab" data-tab="windows" aria-selected="true">Windows</button>
			<button type="button" role="tab" data-tab="linux" aria-selected="false">Linux</button>
			<button type="button" role="tab" data-tab="android" aria-selected="false">Android phone</button>
		</div>

		<div class="g-panel" data-panel="windows" role="tabpanel">
			<div class="g-cols">
				<div class="g-card">
					<h3>With winget <span class="pill">recommended</span><?php echo linklens_winget_live() ? '' : ' <span class="pill soon">Coming soon</span>'; ?></h3>
					<p class="small muted">winget is the app installer built into Windows 10 (1809 and newer) and Windows 11. It downloads LinkLens straight from our official release, checks the file and installs it for you.</p>
					<ol class="g-steps">
						<li>Right-click the <strong>Start</strong> button and choose <strong>Terminal</strong> (on Windows 10: <strong>Windows PowerShell</strong>).</li>
						<li>Copy this command, paste it into the window and press <kbd>Enter</kbd>:<?php linklens_cmd( 'winget install ' . LINKLENS_WINGET_ID ); ?></li>
						<li>If it asks <em>“Do you agree to all the source agreements terms?”</em>, type <kbd>Y</kbd> and press <kbd>Enter</kbd>.</li>
						<li>When Windows asks <em>“Do you want to allow this app to make changes?”</em>, click <strong>Yes</strong>. The installer also sets up the LinkLens Virtual Camera.</li>
						<li>Open <strong>LinkLens</strong> from the Start menu.</li>
					</ol>
					<p class="small muted">Seeing <em>“winget is not recognized”</em>? Install or update <a href="https://apps.microsoft.com/detail/9nblggh4nns1" rel="noopener">App Installer</a> from the Microsoft Store, then open a new Terminal window.</p>
				</div>
				<div class="g-card">
					<h3>With the installer</h3>
					<p class="small muted">The classic way: download the setup file and double-click it.</p>
					<ol class="g-steps">
						<li><a href="<?php echo esc_url( linklens_asset_url( 'LinkLens-Setup.exe' ) ); ?>">Download LinkLens-Setup.exe</a> and open it from your Downloads folder.</li>
						<li>If a blue <em>“Windows protected your PC”</em> box appears, click <strong>More info</strong>, then <strong>Run anyway</strong>. This shows up because the installer is new and not code-signed yet. You can check the file against <code>SHA256SUMS.txt</code> on the <a href="<?php echo esc_url( linklens_releases_url() ); ?>" rel="noopener">release page</a>.</li>
						<li>Click <strong>Yes</strong> on the admin prompt, then <strong>Next</strong> and <strong>Install</strong>.</li>
						<li>Open <strong>LinkLens</strong> from the Start menu or the desktop shortcut.</li>
					</ol>
				</div>
			</div>
			<p class="g-note small"><strong>Using the phone as a microphone?</strong> Install the free <a href="https://vb-audio.com/Cable/" rel="noopener">VB-CABLE</a> driver once and restart your PC. Then pick <strong>LinkLens Virtual Mic</strong> (CABLE Output) in Zoom, Discord or OBS.</p>
		</div>

		<div class="g-panel" data-panel="linux" role="tabpanel">
			<div class="g-cols">
				<div class="g-card">
					<h3>Ubuntu, Debian, Mint, Pop!_OS</h3>
					<ol class="g-steps">
						<li><a href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-amd64.deb' ) ); ?>">Download the .deb package</a>.</li>
						<li>Open a terminal in your Downloads folder and run:<?php linklens_cmd( 'sudo apt install ./LinkLens-linux-amd64.deb' ); ?></li>
						<li>For the virtual camera, make sure the loopback driver is installed:<?php linklens_cmd( 'sudo apt install v4l2loopback-dkms v4l2loopback-utils' ); ?></li>
						<li>Open <strong>LinkLens</strong> from your app menu. If the camera isn’t listed yet, restart once.</li>
					</ol>
				</div>
				<div class="g-card">
					<h3>Any other distro (AppImage)</h3>
					<ol class="g-steps">
						<li><a href="<?php echo esc_url( linklens_asset_url( 'LinkLens-linux-x86_64.AppImage' ) ); ?>">Download the AppImage</a>.</li>
						<li>Make it runnable and start it:<?php linklens_cmd( 'chmod +x LinkLens-linux-x86_64.AppImage && ./LinkLens-linux-x86_64.AppImage' ); ?></li>
						<li>Install <code>v4l2loopback</code> from your distro’s packages for the virtual camera. The app tells you if anything is missing.</li>
					</ol>
				</div>
			</div>
		</div>

		<div class="g-panel" data-panel="android" role="tabpanel">
			<div class="g-cols">
				<div class="g-card">
					<h3>Install the phone app</h3>
					<ol class="g-steps">
						<?php if ( $play ) : ?>
						<li>Get LinkLens from <a href="<?php echo esc_url( $play ); ?>" rel="noopener">Google Play</a>.</li>
						<?php else : ?>
						<li>Download the <a href="<?php echo esc_url( linklens_asset_url( 'LinkLens-android.apk' ) ); ?>">APK</a> on your phone and open it. Allow “Install unknown apps” for your browser when Android asks.</li>
						<?php endif; ?>
						<li>Open LinkLens and allow the camera, microphone and nearby devices permissions.</li>
					</ol>
				</div>
				<div class="g-card">
					<h3>Connect to your computer</h3>
					<ol class="g-steps">
						<li>Put the phone and the computer on the same Wi-Fi, or plug in a USB cable.</li>
						<li>Open LinkLens on both. Your PC shows up on the phone; tap it, or scan the QR code shown on the PC.</li>
						<li>Type the PIN from the PC screen. Done: pick <strong>LinkLens Virtual Camera</strong> in OBS, Zoom, Meet or Teams.</li>
					</ol>
				</div>
			</div>
		</div>

		<div class="g-update" id="update">
			<div class="g-update-head">
				<h3>Updating to a new version</h3>
				<p class="small muted">Your settings and paired phone are kept. Close LinkLens first (also from the system tray), then:</p>
			</div>
			<div class="g-update-grid">
				<div>
					<h4>Windows · winget</h4>
					<p class="small">One command updates it:</p>
					<?php linklens_cmd( 'winget upgrade ' . LINKLENS_WINGET_ID ); ?>
					<p class="small muted">Tip: <code>winget upgrade --all</code> updates every app on your PC at once. To remove LinkLens:</p>
					<?php linklens_cmd( 'winget uninstall ' . LINKLENS_WINGET_ID ); ?>
				</div>
				<div>
					<h4>Windows · installer</h4>
					<p class="small">Download the new <a href="<?php echo esc_url( linklens_asset_url( 'LinkLens-Setup.exe' ) ); ?>">LinkLens-Setup.exe</a> and run it. It installs over the old version; you don’t need to uninstall first.</p>
				</div>
				<div>
					<h4>Linux</h4>
					<p class="small">Download the new <code>.deb</code> and run the same command again:</p>
					<?php linklens_cmd( 'sudo apt install ./LinkLens-linux-amd64.deb' ); ?>
					<p class="small muted">AppImage: replace the old file with the new one.</p>
				</div>
				<div>
					<h4>Android</h4>
					<p class="small"><?php echo $play ? 'Google Play updates the app by itself. To do it now, open LinkLens in the Play Store and tap <strong>Update</strong>.' : 'Download the new APK and open it. It installs over the old app and keeps your settings.'; ?></p>
				</div>
			</div>
			<p class="small muted g-update-foot">Use the same version on the phone and the computer. The current version is shown at the top of the download section.</p>
		</div>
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
