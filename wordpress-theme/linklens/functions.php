<?php
/**
 * LinkLens theme functions.
 */
if ( ! defined( 'ABSPATH' ) ) { exit; }

define( 'LINKLENS_VER', '1.0.0' );

function linklens_setup() {
	add_theme_support( 'title-tag' );
	add_theme_support( 'automatic-feed-links' );
	add_theme_support( 'html5', array( 'search-form', 'gallery', 'caption', 'style', 'script' ) );
	register_nav_menus( array( 'footer' => __( 'Footer links', 'linklens' ) ) );
}
add_action( 'after_setup_theme', 'linklens_setup' );

function linklens_assets() {
	$uri = get_template_directory_uri();
	wp_enqueue_style( 'linklens-fonts', $uri . '/assets/fonts.css', array(), LINKLENS_VER );
	wp_enqueue_style( 'linklens', get_stylesheet_uri(), array( 'linklens-fonts' ), LINKLENS_VER );
	wp_enqueue_script( 'linklens', $uri . '/assets/main.js', array(), LINKLENS_VER, array( 'in_footer' => true, 'strategy' => 'defer' ) );
	wp_localize_script( 'linklens', 'LINKLENS', array( 'repo' => linklens_repo() ) );
}
add_action( 'wp_enqueue_scripts', 'linklens_assets' );

/* Fonts are bundled with the theme; preload the two above the fold. */
function linklens_preload() {
	$f = get_template_directory_uri() . '/assets/fonts/';
	echo '<link rel="preload" href="' . esc_url( $f . 'InstrumentSerif-normal.woff2' ) . '" as="font" type="font/woff2" crossorigin>' . "\n";
	echo '<link rel="preload" href="' . esc_url( $f . 'SchibstedGrotesk-normal.woff2' ) . '" as="font" type="font/woff2" crossorigin>' . "\n";
	echo '<link rel="icon" href="' . esc_url( get_template_directory_uri() . '/assets/favicon.png' ) . '">' . "\n";
	echo '<meta name="theme-color" content="#f2f2f8">' . "\n";
	// The page is designed as a light, paper-like layout: keep browsers and dark-mode extensions from inverting it.
	echo '<meta name="color-scheme" content="light only">' . "\n";
	echo '<meta name="darkreader-lock">' . "\n";
}
add_action( 'wp_head', 'linklens_preload', 1 );

function linklens_meta_description() {
	if ( is_front_page() ) {
		echo '<meta name="description" content="' . esc_attr__( 'Turn your Android phone into a wireless 4K webcam, microphone and speaker for Windows and Linux. Works with OBS, Zoom, Meet, Teams and Discord. Free.', 'linklens' ) . '">' . "\n";
	}
}
add_action( 'wp_head', 'linklens_meta_description', 2 );

/* ---- Settings (Appearance → Customize → LinkLens) ---- */
function linklens_customize( $wp_customize ) {
	$wp_customize->add_section( 'linklens', array( 'title' => 'LinkLens', 'priority' => 30 ) );
	$fields = array(
		'linklens_play_url' => array( 'Google Play link (leave empty until the app is live)', '' ),
		'linklens_repo'     => array( 'GitHub repository (owner/name)', '2kilobyte/LinkLens' ),
		'linklens_contact'  => array( 'Contact email (optional)', '' ),
	);
	foreach ( $fields as $id => $f ) {
		$wp_customize->add_setting( $id, array( 'default' => $f[1], 'sanitize_callback' => 'linklens_sanitize_text' ) );
		$wp_customize->add_control( $id, array( 'label' => $f[0], 'section' => 'linklens', 'type' => 'text' ) );
	}
}
add_action( 'customize_register', 'linklens_customize' );

function linklens_sanitize_text( $v ) { return trim( sanitize_text_field( $v ) ); }

function linklens_repo() {
	$r = get_theme_mod( 'linklens_repo', '2kilobyte/LinkLens' );
	return preg_match( '#^[\w.-]+/[\w.-]+$#', $r ) ? $r : '2kilobyte/LinkLens';
}
function linklens_play_url() { return get_theme_mod( 'linklens_play_url', '' ); }
function linklens_asset_url( $file ) {
	return 'https://github.com/' . linklens_repo() . '/releases/latest/download/' . rawurlencode( $file );
}
function linklens_releases_url() { return 'https://github.com/' . linklens_repo() . '/releases/latest'; }

function linklens_privacy_url() {
	$id = (int) get_option( 'wp_page_for_privacy_policy' );
	if ( $id && 'publish' === get_post_status( $id ) ) { return get_permalink( $id ); }
	$p = get_page_by_path( 'privacy-policy' );
	return $p ? get_permalink( $p ) : home_url( '/privacy-policy/' );
}

/* On activation: show the landing page on the front page and make sure a privacy policy page exists
   (Google Play needs a public privacy policy URL). Existing pages are never overwritten. */
function linklens_activate() {
	$id = (int) get_option( 'wp_page_for_privacy_policy' );
	$page = $id ? get_post( $id ) : null;
	if ( ! $page || 'trash' === $page->post_status ) {
		$page = get_page_by_path( 'privacy-policy' );
	}
	$content = include get_template_directory() . '/inc/privacy-content.php';
	if ( ! $page ) {
		$id = wp_insert_post( array(
			'post_type' => 'page', 'post_status' => 'publish', 'post_title' => 'Privacy Policy',
			'post_name' => 'privacy-policy', 'post_content' => $content,
		) );
	} else {
		$id = $page->ID;
		// WordPress ships a draft "Privacy Policy" page with sample text: replace only that untouched draft.
		if ( 'draft' === $page->post_status ) {
			wp_update_post( array( 'ID' => $id, 'post_status' => 'publish', 'post_content' => $content, 'post_name' => 'privacy-policy' ) );
		}
	}
	if ( $id && ! is_wp_error( $id ) ) { update_option( 'wp_page_for_privacy_policy', $id ); }
	update_option( 'show_on_front', 'posts' );
	update_option( 'blogdescription', 'Your phone as a webcam, mic and speaker for Windows & Linux' );
	if ( ! get_option( 'permalink_structure' ) ) {
		update_option( 'permalink_structure', '/%postname%/' );
		flush_rewrite_rules();
	}
}
add_action( 'after_switch_theme', 'linklens_activate' );
