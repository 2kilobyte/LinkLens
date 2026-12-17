<footer class="foot">
	<div class="wrap foot-in">
		<div>
			<a class="brand" href="<?php echo esc_url( home_url( '/' ) ); ?>"><img src="<?php echo esc_url( get_template_directory_uri() . '/assets/logo.svg' ); ?>" alt="" width="26" height="26"> LinkLens</a>
			<p class="muted">For streamers, teachers, and anyone stuck with a grainy laptop camera.</p>
		</div>
		<ul class="foot-links">
			<li><a href="<?php echo esc_url( home_url( '/#download' ) ); ?>">Download</a></li>
			<li><a href="<?php echo esc_url( linklens_privacy_url() ); ?>">Privacy policy</a></li>
			<li><a href="https://github.com/<?php echo esc_attr( linklens_repo() ); ?>/issues" rel="noopener">Report a bug</a></li>
			<li><a href="https://github.com/<?php echo esc_attr( linklens_repo() ); ?>/releases" rel="noopener">All releases</a></li>
			<?php $mail = get_theme_mod( 'linklens_contact', 'support@timelinesoft.com' ); if ( $mail && is_email( $mail ) ) : ?>
			<li><a href="mailto:<?php echo esc_attr( antispambot( $mail ) ); ?>">Contact</a></li>
			<?php endif; ?>
		</ul>
	</div>
	<div class="wrap fine">© <?php echo esc_html( gmdate( 'Y' ) ); ?> Timeline Soft. Android is a trademark of Google LLC. Windows is a trademark of Microsoft. OBS Studio and other names belong to their owners.</div>
</footer>
<?php wp_footer(); ?>
</body>
</html>
