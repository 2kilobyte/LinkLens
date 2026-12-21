<?php
/* FAQ entries: shown on the landing page and published as FAQPage structured data. */
return array(
	array(
		'q' => 'Is it really free?',
		'a' => 'Yes. The phone app is paid for by ads, and you can use 480p and 720p at 30&nbsp;fps without watching anything. For 1080p, 4K or 60&nbsp;fps you watch one short ad and that quality stays unlocked for the session.',
	),
	array(
		'q' => 'How much delay is there?',
		'a' => 'On a decent 5&nbsp;GHz Wi-Fi network or a USB cable the delay is low enough for calls and live streaming. The app shows the live delay in the corner so you can check your own setup. USB is the safest choice for gaming streams.',
	),
	array(
		'q' => 'Does it work with OBS?',
		'a' => 'Yes. Add a <em>Video Capture Device</em> source and pick <strong>LinkLens Virtual Camera</strong>. For audio, add an <em>Audio Input Capture</em> with <strong>LinkLens Virtual Mic</strong>.',
	),
	array(
		'q' => 'Does my video go through your servers?',
		'a' => 'No. The phone connects straight to your computer on your own network or over USB. There is no account and no cloud relay. See the <a href="%PRIVACY%">privacy policy</a>.',
	),
	array(
		'q' => 'Can I send files between my phone and PC?',
		'a' => '%NEXT%Send any file, or a whole folder, from phone to PC or PC to phone. Photos, videos, ZIP archives, documents: there is no type or size limit, and files go directly over your Wi-Fi or USB cable, not through the cloud. You can also send a link or a piece of text across in one tap.',
	),
	array(
		'q' => 'Can I show my phone screen in OBS or record it?',
		'a' => '%NEXT%Pick <em>Screen</em> in the phone app and your screen shows up on the PC as <strong>LinkLens Virtual Camera</strong>, ready for OBS, recording or a call. On Android&nbsp;10 and newer the phone’s sound comes along through <strong>LinkLens Virtual Mic</strong>. A few apps, such as some streaming services, block their sound from being captured.',
	),
	array(
		'q' => 'Can I install it with winget?',
		'a' => '%WINGET%Open Terminal or PowerShell and run <code>winget install TimelineSoft.LinkLens</code>. winget downloads the official installer from our GitHub release, checks its SHA-256 fingerprint and installs it. Use <code>winget upgrade TimelineSoft.LinkLens</code> to update. See the <a href="#install">install guide</a> for every step.',
	),
	array(
		'q' => 'Windows says “Windows protected your PC”.',
		'a' => 'That is SmartScreen. It appears for new apps that are not code-signed yet. Click <strong>More info</strong>, then <strong>Run anyway</strong>. Or install with winget instead, which installs the same official file from the terminal.',
	),
	array(
		'q' => 'Windows says the camera isn’t found.',
		'a' => 'Close any app that was open during install (Zoom, OBS, your browser) and open it again. If it still isn’t listed, run the installer once more and allow the driver prompt.',
	),
	array(
		'q' => 'Will it drain my phone?',
		'a' => 'Streaming 4K for an hour uses a fair bit of battery, like any video recording. Keep the phone on a charger for long sessions; the app dims the screen while streaming to keep it cool.',
	),
	array(
		'q' => 'Is there a Mac or iPhone version?',
		'a' => 'Not yet. Right now it’s Android phones with Windows and Linux computers.',
	),
);
