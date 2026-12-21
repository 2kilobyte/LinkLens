<?php
/**
 * LinkLens theme functions.
 */
if ( ! defined( 'ABSPATH' ) ) { exit; }

define( 'LINKLENS_VER', '1.6.0' );
define( 'LINKLENS_WINGET_ID', 'TimelineSoft.LinkLens' );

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
	$rel = get_option( 'linklens_release', array() );
	wp_localize_script( 'linklens', 'LINKLENS', array(
		'version'   => linklens_dl_version(),
		'published' => isset( $rel['published'] ) ? $rel['published'] : '',
		'dlLive'    => linklens_dl_show() && linklens_dl_live() ? rest_url( 'linklens/v1/downloads' ) : '',
	) );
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
			$f['a'] = str_replace( '%WINGET%', linklens_winget_live() ? 'Yes. ' : 'Yes, very soon (the package is waiting for Microsoft’s review). ', $f['a'] );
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
	$wp_customize->add_setting( 'linklens_show_downloads', array( 'default' => false, 'sanitize_callback' => 'wp_validate_boolean' ) );
	$wp_customize->add_control( 'linklens_show_downloads', array( 'label' => 'Show download count (Windows + Linux) on the site', 'description' => 'Counts are in Tools → LinkLens downloads.', 'section' => 'linklens', 'type' => 'checkbox' ) );
	$wp_customize->add_setting( 'linklens_downloads_style', array( 'default' => 'rounded', 'sanitize_callback' => function ( $v ) { return 'live' === $v ? 'live' : 'rounded'; } ) );
	$wp_customize->add_control( 'linklens_downloads_style', array( 'label' => 'Download count style', 'section' => 'linklens', 'type' => 'radio', 'choices' => array( 'rounded' => 'Rounded, e.g. 10K+', 'live' => 'Exact live number, e.g. 10,482' ) ) );
	$wp_customize->add_setting( 'linklens_sharing_live', array( 'default' => false, 'sanitize_callback' => 'wp_validate_boolean' ) );
	$wp_customize->add_control( 'linklens_sharing_live', array( 'label' => 'File & link sharing + screen share are released (hides the “Coming in the next update” labels)', 'section' => 'linklens', 'type' => 'checkbox' ) );
	$wp_customize->add_setting( 'linklens_winget_live', array( 'default' => false, 'sanitize_callback' => 'wp_validate_boolean' ) );
	$wp_customize->add_control( 'linklens_winget_live', array( 'label' => 'winget package is live (hides the “Coming soon” labels next to winget install)', 'description' => 'Tick this once “winget install TimelineSoft.LinkLens” works, i.e. after Microsoft merges the package.', 'section' => 'linklens', 'type' => 'checkbox' ) );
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

function linklens_winget_live() { return (bool) get_theme_mod( 'linklens_winget_live', false ); }
/* A terminal command with a copy button. */
function linklens_cmd( $cmd ) {
	echo '<div class="cmd"><code>' . esc_html( $cmd ) . '</code><button type="button" class="cmd-copy" data-copy="' . esc_attr( $cmd ) . '" aria-label="Copy command">Copy</button></div>';
}

function linklens_sanitize_text( $v ) { return trim( sanitize_text_field( $v ) ); }

function linklens_repo() {
	$r = get_theme_mod( 'linklens_repo', '2kilobyte/LinkLens' );
	return preg_match( '#^[\w.-]+/[\w.-]+$#', $r ) ? $r : '2kilobyte/LinkLens';
}
function linklens_play_url() { return get_theme_mod( 'linklens_play_url', '' ); }
function linklens_asset_url( $file ) {
	return linklens_download_url( $file );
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

/* =====================================================================
   LinkLens downloads: files are served from this site; Windows and Linux downloads are counted.
 *
 * - The site copies the files of the latest GitHub release into wp-content/uploads/linklens/
 *   (hourly check, or Tools → LinkLens downloads → "Get latest release now").
 * - Visitors download from /download/<file>. Windows and Linux downloads are counted in the table
 *   {prefix}linklens_downloads (one row per file per day).
 * - The count is hidden until "Show download count" is ticked in Customize → LinkLens.
 ===================================================================== */

const LINKLENS_DL_DB = 2;

/** Files offered for download, with a short label. */
function linklens_dl_files() {
	return array(
		'LinkLens-android.apk'           => 'Android APK',
		'LinkLens-Setup.exe'             => 'Windows',
		'LinkLens-linux-amd64.deb'       => 'Linux .deb',
		'LinkLens-linux-x86_64.AppImage' => 'Linux AppImage',
	);
}

/** Only the computer apps count as downloads (the phone app is counted by Google Play). */
function linklens_dl_counted() {
	return array( 'LinkLens-Setup.exe', 'LinkLens-linux-amd64.deb', 'LinkLens-linux-x86_64.AppImage' );
}

function linklens_dl_table() {
	global $wpdb;
	return $wpdb->prefix . 'linklens_downloads';
}

function linklens_dl_dir() {
	$u = wp_upload_dir( null, false );
	return array( 'dir' => trailingslashit( $u['basedir'] ) . 'linklens', 'url' => trailingslashit( $u['baseurl'] ) . 'linklens' );
}

/* ---- Install: table, rewrite rule, hourly check ---- */
function linklens_dl_install() {
	global $wpdb;
	require_once ABSPATH . 'wp-admin/includes/upgrade.php';
	$t  = linklens_dl_table();
	$cs = $wpdb->get_charset_collate();
	dbDelta( "CREATE TABLE $t (
		file varchar(64) NOT NULL,
		day date NOT NULL,
		count bigint(20) unsigned NOT NULL DEFAULT 0,
		PRIMARY KEY  (file,day)
	) $cs;" );
	$d = linklens_dl_dir();
	if ( ! is_dir( $d['dir'] ) ) { wp_mkdir_p( $d['dir'] ); }
	linklens_dl_rewrite();
	flush_rewrite_rules( false );
	if ( ! wp_next_scheduled( 'linklens_dl_sync' ) ) { wp_schedule_event( time() + 60, 'hourly', 'linklens_dl_sync' ); }
	update_option( 'linklens_dl_db', LINKLENS_DL_DB, false );
}
add_action( 'after_switch_theme', 'linklens_dl_install' );
add_action( 'init', function () {
	linklens_dl_rewrite();
	if ( (int) get_option( 'linklens_dl_db' ) !== LINKLENS_DL_DB ) { linklens_dl_install(); }
} );
add_action( 'switch_theme', function () { wp_clear_scheduled_hook( 'linklens_dl_sync' ); } );

function linklens_dl_rewrite() {
	add_rewrite_rule( '^download/([A-Za-z0-9._-]+)/?$', 'index.php?linklens_dl=$matches[1]', 'top' );
}
add_filter( 'query_vars', function ( $v ) { $v[] = 'linklens_dl'; return $v; } );

/** Public link for a file. Works with or without pretty permalinks. */
function linklens_download_url( $file ) {
	return get_option( 'permalink_structure' )
		? home_url( '/download/' . rawurlencode( $file ) )
		: add_query_arg( 'linklens_dl', rawurlencode( $file ), home_url( '/' ) );
}

/* ---- Serving a download ---- */
add_action( 'template_redirect', function () {
	$file = get_query_var( 'linklens_dl' );
	if ( ! $file ) { return; }
	$files = linklens_dl_files();
	if ( ! isset( $files[ $file ] ) ) {
		status_header( 404 );
		nocache_headers();
		echo 'Not found';
		exit;
	}
	$d   = linklens_dl_dir();
	$rel = get_option( 'linklens_release', array() );
	nocache_headers();
	header( 'X-Robots-Tag: noindex' );
	if ( 'HEAD' !== ( $_SERVER['REQUEST_METHOD'] ?? 'GET' ) && in_array( $file, linklens_dl_counted(), true ) ) { linklens_dl_count( $file ); }
	if ( is_file( $d['dir'] . '/' . $file ) ) {
		$v = isset( $rel['tag'] ) ? $rel['tag'] : '';
		wp_redirect( $d['url'] . '/' . rawurlencode( $file ) . ( $v ? '?v=' . rawurlencode( $v ) : '' ), 302 );
	} else {
		// Only until the first copy to this server has finished.
		wp_redirect( 'https://github.com/' . linklens_repo() . '/releases/latest/download/' . rawurlencode( $file ), 302 );
	}
	exit;
} );

/** Counts one download, skipping bots and repeat clicks from the same visitor within 10 minutes. */
function linklens_dl_count( $file ) {
	global $wpdb;
	$ua = isset( $_SERVER['HTTP_USER_AGENT'] ) ? (string) $_SERVER['HTTP_USER_AGENT'] : '';
	if ( '' === $ua || preg_match( '/bot|crawl|spider|slurp|preview|facebookexternalhit|curl|wget|python|httpclient|headless|monitor/i', $ua ) ) { return; }
	$ip  = isset( $_SERVER['REMOTE_ADDR'] ) ? (string) $_SERVER['REMOTE_ADDR'] : '';
	$key = 'linklens_dl_' . substr( md5( $ip . '|' . $ua . '|' . $file . '|' . wp_salt( 'nonce' ) ), 0, 20 );
	if ( get_transient( $key ) ) { return; }
	set_transient( $key, 1, 10 * MINUTE_IN_SECONDS );
	$t = linklens_dl_table();
	$wpdb->query( $wpdb->prepare( "INSERT INTO $t (file, day, count) VALUES (%s, %s, 1) ON DUPLICATE KEY UPDATE count = count + 1", $file, current_time( 'Y-m-d' ) ) ); // phpcs:ignore
	delete_transient( 'linklens_dl_stats' );
}

/* ---- Numbers ---- */
function linklens_dl_stats() {
	$s = get_transient( 'linklens_dl_stats' );
	if ( is_array( $s ) ) { return $s; }
	global $wpdb;
	$t     = linklens_dl_table();
	$rows  = $wpdb->get_results( "SELECT file, SUM(count) AS n FROM $t GROUP BY file", ARRAY_A ); // phpcs:ignore
	$files = array_fill_keys( linklens_dl_counted(), 0 );
	$total = 0;
	foreach ( (array) $rows as $r ) {
		if ( ! isset( $files[ $r['file'] ] ) ) { continue; }
		$files[ $r['file'] ] = (int) $r['n'];
		$total += (int) $r['n'];
	}
	$today = (int) $wpdb->get_var( $wpdb->prepare( "SELECT SUM(count) FROM $t WHERE day = %s", current_time( 'Y-m-d' ) ) ); // phpcs:ignore
	$week  = (int) $wpdb->get_var( $wpdb->prepare( "SELECT SUM(count) FROM $t WHERE day >= %s", gmdate( 'Y-m-d', current_time( 'timestamp' ) - 6 * DAY_IN_SECONDS ) ) ); // phpcs:ignore
	$s     = array( 'total' => $total, 'today' => $today, 'week' => $week, 'files' => $files );
	set_transient( 'linklens_dl_stats', $s, 5 * MINUTE_IN_SECONDS );
	return $s;
}

/** 7 → "7", 1234 → "1.2K+", 10450 → "10K+", 2300000 → "2.3M+". Always rounded down. */
function linklens_dl_short( $n ) {
	$n = (int) $n;
	if ( $n < 1000 ) { return (string) $n; }
	if ( $n < 10000 ) { return rtrim( rtrim( number_format( floor( $n / 100 ) / 10, 1 ), '0' ), '.' ) . 'K+'; }
	if ( $n < 1000000 ) { return floor( $n / 1000 ) . 'K+'; }
	return rtrim( rtrim( number_format( floor( $n / 100000 ) / 10, 1 ), '0' ), '.' ) . 'M+';
}

function linklens_dl_show() { return (bool) get_theme_mod( 'linklens_show_downloads', false ); }
function linklens_dl_live() { return 'live' === get_theme_mod( 'linklens_downloads_style', 'rounded' ); }

/** Text for the site, e.g. "10K+" or "10,482". Empty while hidden. */
function linklens_dl_display() {
	if ( ! linklens_dl_show() ) { return ''; }
	$n = linklens_dl_stats()['total'];
	return linklens_dl_live() ? number_format_i18n( $n ) : linklens_dl_short( $n );
}

add_action( 'rest_api_init', function () {
	register_rest_route( 'linklens/v1', '/downloads', array(
		'methods'             => 'GET',
		'permission_callback' => '__return_true',
		'callback'            => function () {
			if ( ! linklens_dl_show() ) { return new WP_Error( 'hidden', 'Not public', array( 'status' => 404 ) ); }
			$n = linklens_dl_stats()['total'];
			return array( 'total' => $n, 'short' => linklens_dl_short( $n ), 'display' => linklens_dl_display() );
		},
	) );
} );

/* ---- Copying the latest release to this server ---- */
add_action( 'linklens_dl_sync', function () { linklens_dl_sync( false ); } );

/**
 * Copies the latest release's files here. Keeps the current files until every new file has arrived,
 * so a release whose files are still being built is simply picked up on a later run.
 */
function linklens_dl_sync( $force ) {
	if ( get_transient( 'linklens_dl_syncing' ) ) { return 'Already running, try again in a few minutes.'; }
	set_transient( 'linklens_dl_syncing', 1, 20 * MINUTE_IN_SECONDS );
	try {
		$res = wp_remote_get( 'https://api.github.com/repos/' . linklens_repo() . '/releases/latest', array(
			'timeout' => 20,
			'headers' => array( 'Accept' => 'application/vnd.github+json', 'User-Agent' => 'LinkLens-site' ),
		) );
		if ( is_wp_error( $res ) || 200 !== wp_remote_retrieve_response_code( $res ) ) {
			return linklens_dl_status( 'Could not reach GitHub: ' . ( is_wp_error( $res ) ? $res->get_error_message() : wp_remote_retrieve_response_code( $res ) ) );
		}
		$rel = json_decode( wp_remote_retrieve_body( $res ), true );
		$tag = isset( $rel['tag_name'] ) ? (string) $rel['tag_name'] : '';
		$cur = get_option( 'linklens_release', array() );
		$d   = linklens_dl_dir();
		$all_here = true;
		foreach ( array_keys( linklens_dl_files() ) as $f ) { if ( ! is_file( $d['dir'] . '/' . $f ) ) { $all_here = false; } }
		if ( ! $force && $all_here && isset( $cur['tag'] ) && $cur['tag'] === $tag ) { return linklens_dl_status( 'Up to date (' . $tag . ').' ); }

		$assets = array();
		foreach ( (array) ( $rel['assets'] ?? array() ) as $a ) { $assets[ $a['name'] ] = $a; }
		$missing = array_diff( array_keys( linklens_dl_files() ), array_keys( $assets ) );
		if ( $missing ) { return linklens_dl_status( $tag . ' is not complete yet (missing ' . implode( ', ', $missing ) . '). Will retry within the hour.' ); }

		if ( function_exists( 'set_time_limit' ) ) { @set_time_limit( 0 ); } // phpcs:ignore
		wp_mkdir_p( $d['dir'] );
		$tmp  = $d['dir'] . '/.incoming';
		wp_mkdir_p( $tmp );
		$info = array();
		foreach ( array_keys( linklens_dl_files() ) as $f ) {
			$a    = $assets[ $f ];
			$dest = $tmp . '/' . $f;
			$r    = wp_remote_get( $a['browser_download_url'], array( 'timeout' => 900, 'stream' => true, 'filename' => $dest, 'headers' => array( 'User-Agent' => 'LinkLens-site' ) ) );
			if ( is_wp_error( $r ) || 200 !== wp_remote_retrieve_response_code( $r ) || filesize( $dest ) !== (int) $a['size'] ) {
				return linklens_dl_status( 'Copy of ' . $f . ' failed' . ( is_wp_error( $r ) ? ': ' . $r->get_error_message() : '' ) . '. Old files are still served.' );
			}
			$info[ $f ] = array( 'size' => (int) $a['size'], 'sha256' => hash_file( 'sha256', $dest ) );
		}
		foreach ( array_keys( $info ) as $f ) { rename( $tmp . '/' . $f, $d['dir'] . '/' . $f ); }
		@rmdir( $tmp ); // phpcs:ignore
		if ( ! is_file( $d['dir'] . '/index.html' ) ) { file_put_contents( $d['dir'] . '/index.html', '' ); }
		update_option( 'linklens_release', array(
			'tag'       => $tag,
			'published' => isset( $rel['published_at'] ) ? $rel['published_at'] : '',
			'synced'    => time(),
			'files'     => $info,
		), false );
		return linklens_dl_status( 'Copied ' . $tag . ' to this server.' );
	} finally {
		delete_transient( 'linklens_dl_syncing' );
	}
}

function linklens_dl_status( $msg ) {
	update_option( 'linklens_dl_status', array( 'msg' => $msg, 'at' => time() ), false );
	return $msg;
}

/** "1.2.0" of the copy on this server, or ''. */
function linklens_dl_version() {
	$r = get_option( 'linklens_release', array() );
	return isset( $r['tag'] ) ? ltrim( $r['tag'], 'vV' ) : '';
}

/* ---- Admin page: Tools → LinkLens downloads ---- */
add_action( 'admin_menu', function () {
	add_management_page( 'LinkLens downloads', 'LinkLens downloads', 'manage_options', 'linklens-downloads', 'linklens_dl_admin' );
} );

add_action( 'admin_post_linklens_dl_sync', function () {
	if ( ! current_user_can( 'manage_options' ) ) { wp_die( 'Not allowed' ); }
	check_admin_referer( 'linklens_dl_sync' );
	linklens_dl_sync( true );
	wp_safe_redirect( admin_url( 'tools.php?page=linklens-downloads&synced=1' ) );
	exit;
} );

function linklens_dl_admin() {
	$s     = linklens_dl_stats();
	$files = linklens_dl_files();
	$rel   = get_option( 'linklens_release', array() );
	$st    = get_option( 'linklens_dl_status', array() );
	global $wpdb;
	$t    = linklens_dl_table();
	$days = $wpdb->get_results( "SELECT day, SUM(count) AS n FROM $t GROUP BY day ORDER BY day DESC LIMIT 30", ARRAY_A ); // phpcs:ignore
	echo '<div class="wrap"><h1>LinkLens downloads</h1>';
	echo '<p style="font-size:15px">Total: <strong style="font-size:22px">' . esc_html( number_format_i18n( $s['total'] ) ) . '</strong> &nbsp; · &nbsp; Today: <strong>' . esc_html( number_format_i18n( $s['today'] ) ) . '</strong> &nbsp; · &nbsp; Last 7 days: <strong>' . esc_html( number_format_i18n( $s['week'] ) ) . '</strong></p>';
	echo '<p>On the site: ' . ( linklens_dl_show() ? '<strong>shown</strong> as “' . esc_html( linklens_dl_display() ) . ' downloads”' : '<strong>hidden</strong>' ) . '. Change it in <a href="' . esc_url( admin_url( 'customize.php?autofocus[section]=linklens' ) ) . '">Customize → LinkLens</a>.</p>';
	echo '<table class="widefat striped" style="max-width:720px"><thead><tr><th>File</th><th>Downloads</th><th>Size</th><th>SHA-256</th></tr></thead><tbody>';
	foreach ( $files as $f => $label ) {
		$i = isset( $rel['files'][ $f ] ) ? $rel['files'][ $f ] : null;
		$n = isset( $s['files'][ $f ] ) ? number_format_i18n( $s['files'][ $f ] ) : 'not counted';
		echo '<tr><td>' . esc_html( $label ) . '<br><code>' . esc_html( $f ) . '</code></td><td>' . esc_html( $n ) . '</td><td>' . ( $i ? esc_html( size_format( $i['size'], 1 ) ) : '–' ) . '</td><td><code style="font-size:11px">' . ( $i ? esc_html( $i['sha256'] ) : '–' ) . '</code></td></tr>';
	}
	echo '</tbody></table>';
	echo '<h2>Files on this server</h2><p>Version: <strong>' . esc_html( isset( $rel['tag'] ) ? $rel['tag'] : 'none yet' ) . '</strong>' . ( isset( $rel['synced'] ) ? ', copied ' . esc_html( human_time_diff( $rel['synced'] ) ) . ' ago' : '' ) . '.</p>';
	if ( $st ) { echo '<p>Last check (' . esc_html( human_time_diff( $st['at'] ) ) . ' ago): ' . esc_html( $st['msg'] ) . '</p>'; }
	echo '<p>The site checks GitHub every hour and copies a new release here once all its files are built.</p>';
	echo '<form method="post" action="' . esc_url( admin_url( 'admin-post.php' ) ) . '"><input type="hidden" name="action" value="linklens_dl_sync">';
	wp_nonce_field( 'linklens_dl_sync' );
	submit_button( 'Get latest release now', 'primary', 'submit', false );
	echo '</form>';
	if ( $days ) {
		echo '<h2>Last 30 days</h2><table class="widefat striped" style="max-width:320px"><tbody>';
		foreach ( $days as $d ) { echo '<tr><td>' . esc_html( $d['day'] ) . '</td><td>' . esc_html( number_format_i18n( $d['n'] ) ) . '</td></tr>'; }
		echo '</tbody></table>';
	}
	echo '</div>';
}
