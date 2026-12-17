<?php
/**
 * LinkLens theme functions.
 */
if ( ! defined( 'ABSPATH' ) ) { exit; }

define( 'LINKLENS_VER', '1.4.0' );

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

function linklens_faq() {
	static $faq = null;
	if ( null === $faq ) {
		$faq = include get_template_directory() . '/inc/faq.php';
		foreach ( $faq as &$f ) {
			$f['a'] = str_replace( '%PRIVACY%', esc_url( linklens_privacy_url() ), $f['a'] );
			$f['a'] = str_replace( '%NEXT%', linklens_sharing_live() ? 'Yes. ' : 'Yes, from the next update. ', $f['a'] );
		}
		unset( $f );
	}
	return $faq;
}

/* ---- SEO: description, canonical, Open Graph, Twitter card, structured data ---- */
function linklens_seo_description() {
	if ( is_front_page() ) {
		return 'Turn your Android phone into a wireless HD and 4K webcam, microphone and speaker for Windows 10/11 and Linux, and send files, folders and links between phone and PC. Works with OBS, Zoom, Meet, Teams and Discord. Free.';
	}
	if ( is_singular() ) {
		$p = get_post();
		$t = has_excerpt( $p ) ? get_the_excerpt( $p ) : wp_strip_all_tags( strip_shortcodes( $p->post_content ) );
		return wp_trim_words( preg_replace( '/\s+/', ' ', $t ), 30, '…' );
	}
	return get_bloginfo( 'description' );
}

function linklens_document_title( $title ) {
	if ( is_front_page() ) {
		return 'LinkLens: Phone as Webcam, Mic & Speaker + File Transfer for PC (Windows & Linux)';
	}
	return $title;
}
add_filter( 'pre_get_document_title', 'linklens_document_title' );

function linklens_seo_head() {
	// Leave it to a dedicated SEO plugin if one is installed.
	if ( defined( 'WPSEO_VERSION' ) || defined( 'RANK_MATH_VERSION' ) || defined( 'SITESEO_VERSION' ) || class_exists( 'AIOSEO\Plugin\AIOSEO' ) ) { return; }

	$desc  = linklens_seo_description();
	$url   = is_front_page() ? home_url( '/' ) : ( is_singular() ? get_permalink() : '' );
	$title = wp_get_document_title();
	$img   = get_template_directory_uri() . '/assets/og-image.jpg';

	echo '<meta name="description" content="' . esc_attr( $desc ) . '">' . "\n";
	if ( is_front_page() && $url ) {
		echo '<link rel="canonical" href="' . esc_url( $url ) . '">' . "\n"; // core prints canonical only for single posts/pages
	}
	echo '<meta property="og:type" content="' . ( is_front_page() ? 'website' : 'article' ) . '">' . "\n";
	echo '<meta property="og:site_name" content="LinkLens">' . "\n";
	echo '<meta property="og:title" content="' . esc_attr( $title ) . '">' . "\n";
	echo '<meta property="og:description" content="' . esc_attr( $desc ) . '">' . "\n";
	if ( $url ) { echo '<meta property="og:url" content="' . esc_url( $url ) . '">' . "\n"; }
	echo '<meta property="og:image" content="' . esc_url( $img ) . '">' . "\n";
	echo '<meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">' . "\n";
	echo '<meta property="og:image:alt" content="A phone on a tripod streaming to a laptop as a webcam">' . "\n";
	echo '<meta name="twitter:card" content="summary_large_image">' . "\n";

	if ( ! is_front_page() ) { return; }

	$downloads = array(
		linklens_asset_url( 'LinkLens-Setup.exe' ),
		linklens_asset_url( 'LinkLens-linux-amd64.deb' ),
		linklens_asset_url( 'LinkLens-linux-x86_64.AppImage' ),
		linklens_asset_url( 'LinkLens-android.apk' ),
	);
	if ( linklens_play_url() ) { array_unshift( $downloads, linklens_play_url() ); }

	$graph = array(
		array(
			'@type'               => 'SoftwareApplication',
			'name'                => 'LinkLens',
			'description'         => $desc,
			'url'                 => home_url( '/' ),
			'image'               => $img,
			'applicationCategory' => 'MultimediaApplication',
			'operatingSystem'     => 'Windows 10, Windows 11, Linux, Android 8.0+',
			'downloadUrl'         => $downloads,
			'offers'              => array( '@type' => 'Offer', 'price' => '0', 'priceCurrency' => 'USD' ),
			'featureList'         => 'Phone as webcam up to 4K 60fps; phone as microphone; phone as PC speaker; Wi-Fi and USB; OBS Studio support' . ( linklens_sharing_live() ? '; phone screen sharing with phone sound; file and folder transfer between phone and PC; text and link sharing' : '' ),
		),
		array(
			'@type'      => 'FAQPage',
			'mainEntity' => array_map( function ( $f ) {
				return array( '@type' => 'Question', 'name' => $f['q'], 'acceptedAnswer' => array( '@type' => 'Answer', 'text' => html_entity_decode( wp_strip_all_tags( $f['a'] ), ENT_QUOTES, 'UTF-8' ) ) );
			}, linklens_faq() ),
		),
	);
	echo '<script type="application/ld+json">' . wp_json_encode( array( '@context' => 'https://schema.org', '@graph' => $graph ), JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE ) . '</script>' . "\n";
}
add_action( 'wp_head', 'linklens_seo_head', 2 );

/* ---- Settings (Appearance → Customize → LinkLens) ---- */
function linklens_customize( $wp_customize ) {
	$wp_customize->add_section( 'linklens', array( 'title' => 'LinkLens', 'priority' => 30 ) );
	$fields = array(
		'linklens_play_url' => array( 'Google Play link (leave empty until the app is live)', '' ),
		'linklens_repo'     => array( 'GitHub repository (owner/name)', '2kilobyte/LinkLens' ),
		'linklens_contact'  => array( 'Contact email (optional)', 'support@timelinesoft.com' ),
	);
	$wp_customize->add_setting( 'linklens_sharing_live', array( 'default' => false, 'sanitize_callback' => 'wp_validate_boolean' ) );
	$wp_customize->add_control( 'linklens_sharing_live', array( 'label' => 'File & link sharing + screen share are released (hides the “Coming in the next update” labels)', 'section' => 'linklens', 'type' => 'checkbox' ) );
	foreach ( $fields as $id => $f ) {
		$wp_customize->add_setting( $id, array( 'default' => $f[1], 'sanitize_callback' => 'linklens_sanitize_text' ) );
		$wp_customize->add_control( $id, array( 'label' => $f[0], 'section' => 'linklens', 'type' => 'text' ) );
	}
}
add_action( 'customize_register', 'linklens_customize' );

function linklens_sharing_live() { return (bool) get_theme_mod( 'linklens_sharing_live', false ); }
function linklens_sharing_soon_badge() {
	return linklens_sharing_live() ? '' : '<span class="pill soon">Coming in the next update</span>';
}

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
