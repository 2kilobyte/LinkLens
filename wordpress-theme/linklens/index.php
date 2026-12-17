<?php
/* Fallback template. The landing page lives in front-page.php. */
if ( is_front_page() ) { get_template_part( 'front-page' ); return; }
get_header( 'plain' ); ?>
<main class="prose wrap">
<?php if ( have_posts() ) : while ( have_posts() ) : the_post(); ?>
	<article <?php post_class(); ?>>
		<h1><?php the_title(); ?></h1>
		<?php the_content(); ?>
	</article>
<?php endwhile; else : ?>
	<h1>Nothing here</h1>
	<p><a href="<?php echo esc_url( home_url( '/' ) ); ?>">Back to the LinkLens home page</a></p>
<?php endif; ?>
</main>
<?php get_footer();
