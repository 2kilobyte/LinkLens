<!doctype html>
<html <?php language_attributes(); ?>>
<head>
<meta charset="<?php bloginfo( 'charset' ); ?>">
<meta name="viewport" content="width=device-width, initial-scale=1">
<?php wp_head(); ?>
</head>
<body <?php body_class( 'plain' ); ?>>
<?php wp_body_open(); ?>
<header class="top"><div class="wrap top-in">
	<a class="brand" href="<?php echo esc_url( home_url( '/' ) ); ?>"><img src="<?php echo esc_url( get_template_directory_uri() . '/assets/logo.svg' ); ?>" alt="" width="30" height="30"> LinkLens</a>
	<a class="btn btn-small" href="<?php echo esc_url( home_url( '/#download' ) ); ?>">Download</a>
</div></header>
