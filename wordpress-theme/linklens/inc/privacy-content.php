<?php
/* Default privacy policy text, used once when the theme is activated. Edit the page in wp-admin afterwards. */
return <<<'HTML'
<!-- wp:paragraph --><p><em>Last updated: December 2026</em></p><!-- /wp:paragraph -->
<!-- wp:heading --><h2>The short version</h2><!-- /wp:heading -->
<!-- wp:paragraph --><p>LinkLens sends your phone’s camera and microphone, and your computer’s audio, directly between your own devices over your local network (Wi-Fi, hotspot or USB). We don’t run servers that receive your video or audio, and we never record, store or upload it.</p><!-- /wp:paragraph -->
<!-- wp:heading --><h2>What the apps handle</h2><!-- /wp:heading -->
<!-- wp:list --><ul><li><strong>Camera and microphone (Android app):</strong> used only while you are streaming, and sent only to the computer you connected to.</li><li><strong>Local network:</strong> both apps use your local network to find each other (mDNS) and connect. A random device ID and the device names are exchanged so the computer can remember paired phones. This stays on your devices.</li><li><strong>Settings:</strong> stored locally on each device.</li></ul><!-- /wp:list -->
<!-- wp:heading --><h2>Advertising</h2><!-- /wp:heading -->
<!-- wp:paragraph --><p>The Android app is free and shows ads from Google AdMob. Google may collect and use device identifiers (such as the advertising ID), IP address and ad interaction data to show and measure ads, as described in <a href="https://policies.google.com/technologies/partner-sites">how Google uses information from sites or apps that use its services</a>. Where the law requires it (for example in the EEA and the UK), the app asks for your consent first, and you can change your choice any time under Settings → Privacy &amp; ad choices.</p><!-- /wp:paragraph -->
<!-- wp:paragraph --><p>The Windows and Linux apps have no ads and no analytics.</p><!-- /wp:paragraph -->
<!-- wp:heading --><h2>Children</h2><!-- /wp:heading -->
<!-- wp:paragraph --><p>LinkLens is not directed at children under 13.</p><!-- /wp:paragraph -->
<!-- wp:heading --><h2>Contact</h2><!-- /wp:heading -->
<!-- wp:paragraph --><p>Questions about this policy? Open an issue on <a href="https://github.com/2kilobyte/LinkLens/issues">our GitHub page</a>.</p><!-- /wp:paragraph -->
HTML;
