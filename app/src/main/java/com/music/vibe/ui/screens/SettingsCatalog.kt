package com.music.vibe.ui.screens

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.music.vibe.R

/** Visual clusters that lightly group the 10 top-level categories on the Settings root screen. */
enum class SettingsCluster(
    @StringRes val headerRes: Int,
) {
    LISTENING(R.string.settings_cluster_listening),
    EXPERIENCE_LIBRARY(R.string.settings_cluster_experience_library),
    CONTROLS_SYSTEM(R.string.settings_cluster_controls_system),
}

/**
 * The 10 sorted top-level Settings categories.
 *
 * Persisted across process death / configuration changes via [key] in `rememberSaveable`.
 */
enum class SettingsCategory(
    val key: String,
    @StringRes val titleRes: Int,
    @StringRes val defaultSubtitleRes: Int,
    val icon: ImageVector,
    val cluster: SettingsCluster,
) {
    ACCOUNT_SOCIAL(
        key = "account_social",
        titleRes = R.string.settings_cat_account_social,
        defaultSubtitleRes = R.string.settings_cat_account_social_subtitle,
        icon = Icons.Rounded.Person,
        cluster = SettingsCluster.LISTENING,
    ),
    AUDIO_SOURCES(
        key = "audio_sources",
        titleRes = R.string.settings_cat_audio_sources,
        defaultSubtitleRes = R.string.settings_cat_audio_sources_subtitle,
        icon = Icons.Rounded.GraphicEq,
        cluster = SettingsCluster.LISTENING,
    ),
    PLAYBACK_SOUND(
        key = "playback_sound",
        titleRes = R.string.settings_cat_playback_sound,
        defaultSubtitleRes = R.string.settings_cat_playback_sound_subtitle,
        icon = Icons.Rounded.Tune,
        cluster = SettingsCluster.LISTENING,
    ),
    APPEARANCE_LYRICS(
        key = "appearance_lyrics",
        titleRes = R.string.settings_cat_appearance_lyrics,
        defaultSubtitleRes = R.string.settings_cat_appearance_lyrics_subtitle,
        icon = Icons.Rounded.Palette,
        cluster = SettingsCluster.EXPERIENCE_LIBRARY,
    ),
    DOWNLOADS(
        key = "downloads",
        titleRes = R.string.settings_cat_downloads,
        defaultSubtitleRes = R.string.settings_cat_downloads_subtitle,
        icon = Icons.Rounded.Download,
        cluster = SettingsCluster.EXPERIENCE_LIBRARY,
    ),
    LOCAL_STORAGE(
        key = "local_storage",
        titleRes = R.string.settings_cat_local_storage,
        defaultSubtitleRes = R.string.settings_cat_local_storage_subtitle,
        icon = Icons.Rounded.Folder,
        cluster = SettingsCluster.EXPERIENCE_LIBRARY,
    ),
    DATA_REPLAY(
        key = "data_replay",
        titleRes = R.string.settings_cat_data_replay,
        defaultSubtitleRes = R.string.settings_cat_data_replay_subtitle,
        icon = Icons.Rounded.BarChart,
        cluster = SettingsCluster.EXPERIENCE_LIBRARY,
    ),
    PLAYER_QUEUE(
        key = "player_queue",
        titleRes = R.string.settings_cat_player_queue,
        defaultSubtitleRes = R.string.settings_cat_player_queue_subtitle,
        icon = Icons.Rounded.PlaylistPlay,
        cluster = SettingsCluster.CONTROLS_SYSTEM,
    ),
    SYSTEM_PERFORMANCE(
        key = "system_performance",
        titleRes = R.string.settings_cat_system_performance,
        defaultSubtitleRes = R.string.settings_cat_system_performance_subtitle,
        icon = Icons.Rounded.Speed,
        cluster = SettingsCluster.CONTROLS_SYSTEM,
    ),
    ABOUT_UPDATES(
        key = "about_updates",
        titleRes = R.string.settings_cat_about_updates,
        defaultSubtitleRes = R.string.settings_cat_about_updates_subtitle,
        icon = Icons.Rounded.Info,
        cluster = SettingsCluster.CONTROLS_SYSTEM,
    ),
    ;

    val testTag: String
        get() = "settings_category_$key"

    companion object {
        private val byKey: Map<String, SettingsCategory> = entries.associateBy { it.key }

        fun fromKey(key: String?): SettingsCategory? = key?.let { byKey[it] }
    }
}

/**
 * Grouped sub-types shown as distinct inset cards inside each [SettingsCategory] sub-screen
 * and used to label live search result groups.
 */
enum class SettingsSubType(
    val key: String,
    val category: SettingsCategory,
    @StringRes val headerRes: Int,
) {
    // 1. Account & Social
    ACCOUNTS_INTEGRATIONS("accounts_integrations", SettingsCategory.ACCOUNT_SOCIAL, R.string.settings_sub_accounts_integrations),
    SOCIAL_LISTENING("social_listening", SettingsCategory.ACCOUNT_SOCIAL, R.string.settings_sub_social_listening),

    // 2. Audio & Sources
    MUSIC_SOURCES("music_sources", SettingsCategory.AUDIO_SOURCES, R.string.settings_sub_music_sources),
    STREAMING_QUALITY("streaming_quality", SettingsCategory.AUDIO_SOURCES, R.string.settings_sub_streaming_quality),
    IMMERSIVE_AUDIO("immersive_audio", SettingsCategory.AUDIO_SOURCES, R.string.settings_sub_immersive_audio),

    // 3. Playback & Sound
    AUDIO_OUTPUT_FIDELITY("audio_output_fidelity", SettingsCategory.PLAYBACK_SOUND, R.string.settings_sub_audio_output_fidelity),
    TRANSITIONS_MIXING("transitions_mixing", SettingsCategory.PLAYBACK_SOUND, R.string.settings_sub_transitions_mixing),
    SOUND_SHAPING("sound_shaping", SettingsCategory.PLAYBACK_SOUND, R.string.settings_sub_sound_shaping),

    // 4. Appearance & Lyrics
    THEME_MOTION("theme_motion", SettingsCategory.APPEARANCE_LYRICS, R.string.settings_sub_theme_motion),
    LIQUID_GLASS("liquid_glass", SettingsCategory.APPEARANCE_LYRICS, R.string.settings_sub_liquid_glass),
    NOW_PLAYING_COVER_ART("now_playing_cover_art", SettingsCategory.APPEARANCE_LYRICS, R.string.settings_sub_now_playing_cover_art),
    LYRICS("lyrics", SettingsCategory.APPEARANCE_LYRICS, R.string.settings_sub_lyrics),

    // 5. Downloads
    DOWNLOAD_QUALITY_NETWORK("download_quality_network", SettingsCategory.DOWNLOADS, R.string.settings_sub_download_quality_network),
    DOWNLOAD_STORAGE_EXPORT("download_storage_export", SettingsCategory.DOWNLOADS, R.string.settings_sub_download_storage_export),

    // 6. Local Music & Storage
    LOCAL_AUDIO_LIBRARY("local_audio_library", SettingsCategory.LOCAL_STORAGE, R.string.settings_sub_local_audio_library),
    CACHE_STORAGE("cache_storage", SettingsCategory.LOCAL_STORAGE, R.string.settings_sub_cache_storage),

    // 7. Data & Replay
    LISTENING_INSIGHTS("listening_insights", SettingsCategory.DATA_REPLAY, R.string.settings_sub_listening_insights),
    BACKUP_RESTORE("backup_restore", SettingsCategory.DATA_REPLAY, R.string.settings_sub_backup_restore),

    // 8. Player & Queue
    QUEUE_DISCOVERY("queue_discovery", SettingsCategory.PLAYER_QUEUE, R.string.settings_sub_queue_discovery),
    PLAYER_CONTROLS("player_controls", SettingsCategory.PLAYER_QUEUE, R.string.settings_sub_player_controls),

    // 9. System & Performance
    DISPLAY_PERFORMANCE("display_performance", SettingsCategory.SYSTEM_PERFORMANCE, R.string.settings_sub_display_performance),
    LOCALIZATION("localization", SettingsCategory.SYSTEM_PERFORMANCE, R.string.settings_sub_localization),
    ADVANCED_DIAGNOSTICS("advanced_diagnostics", SettingsCategory.SYSTEM_PERFORMANCE, R.string.settings_sub_advanced_diagnostics),

    // 10. About & Updates
    APP_UPDATES("app_updates", SettingsCategory.ABOUT_UPDATES, R.string.settings_sub_app_updates),
    COMMUNITY_INFO("community_info", SettingsCategory.ABOUT_UPDATES, R.string.settings_sub_community_info),
}

/**
 * Canonical single-source-of-truth registry of every setting row in Vibe Music.
 *
 * Both the category sub-screens and live cross-category search render from this exact list so
 * the two views can never drift apart, and unit tests can assert that every row belongs to
 * exactly one category and is reachable by search.
 */
enum class SettingRowId(
    val key: String,
    val subType: SettingsSubType,
    @StringRes val titleRes: Int,
    val staticKeywords: List<String>,
    val divided: Boolean = true,
) {
    // 1. Account & Social
    ACCOUNT_INTEGRATIONS(
        key = "account_integrations",
        subType = SettingsSubType.ACCOUNTS_INTEGRATIONS,
        titleRes = R.string.account_integrations,
        staticKeywords = listOf("account", "integrations", "scrobbling", "last.fm", "listenbrainz", "discord", "spotify", "youtube", "sign in"),
    ),
    LISTEN_TOGETHER(
        key = "listen_together",
        subType = SettingsSubType.SOCIAL_LISTENING,
        titleRes = R.string.listen_together,
        staticKeywords = listOf("listen together", "jam", "party", "sync", "friends"),
    ),

    // 2. Audio & Sources
    SOURCES(
        key = "sources",
        subType = SettingsSubType.MUSIC_SOURCES,
        titleRes = R.string.source,
        staticKeywords = listOf("sources", "source", "addon", "lossless", "flac", "jiosaavn", "youtube", "smb", "webdav", "quality"),
    ),
    ON_WIFI(
        key = "on_wifi",
        subType = SettingsSubType.STREAMING_QUALITY,
        titleRes = R.string.on_wifi,
        staticKeywords = listOf("wi-fi", "wifi", "streaming quality", "quality", "audio quality"),
    ),
    ON_MOBILE_DATA(
        key = "on_mobile_data",
        subType = SettingsSubType.STREAMING_QUALITY,
        titleRes = R.string.on_mobile_data,
        staticKeywords = listOf("mobile data", "cellular", "streaming quality", "quality", "audio quality"),
    ),
    DOLBY_ATMOS(
        key = "dolby_atmos",
        subType = SettingsSubType.IMMERSIVE_AUDIO,
        titleRes = R.string.dolby_atmos,
        staticKeywords = listOf("dolby", "atmos", "surround", "e-ac-3", "quality"),
    ),

    // 3. Playback & Sound
    OUTPUT_PRECISION(
        key = "output_precision",
        subType = SettingsSubType.AUDIO_OUTPUT_FIDELITY,
        titleRes = R.string.output_precision,
        staticKeywords = listOf("output precision", "pcm", "bit depth", "sample rate", "dac", "quality"),
    ),
    PREFER_USB_DAC(
        key = "prefer_usb_dac",
        subType = SettingsSubType.AUDIO_OUTPUT_FIDELITY,
        titleRes = R.string.prefer_usb_dac,
        staticKeywords = listOf("usb dac", "headphone", "output", "usb", "dac", "driver", "quality"),
    ),
    HIGH_FIDELITY_OUTPUT(
        key = "high_fidelity_output",
        subType = SettingsSubType.AUDIO_OUTPUT_FIDELITY,
        titleRes = R.string.high_fidelity_output,
        staticKeywords = listOf("high fidelity", "bitperfect", "bit-exact", "fidelity", "dsp", "source", "clean", "audio", "flat", "quality"),
    ),
    LOUDNESS_NORMALIZATION(
        key = "loudness_normalization",
        subType = SettingsSubType.AUDIO_OUTPUT_FIDELITY,
        titleRes = R.string.loudness_normalization,
        staticKeywords = listOf("loudness", "volume", "normalize", "replaygain", "lufs"),
    ),
    LOUDNESS_OFF_ON_SPEAKER(
        key = "loudness_off_on_speaker",
        subType = SettingsSubType.AUDIO_OUTPUT_FIDELITY,
        titleRes = R.string.loudness_off_on_speaker,
        staticKeywords = listOf("loudness", "speaker", "normalize"),
        divided = false,
    ),
    CROSSFADE(
        key = "crossfade",
        subType = SettingsSubType.TRANSITIONS_MIXING,
        titleRes = R.string.crossfade,
        staticKeywords = listOf("crossfade", "fade", "gapless"),
    ),
    AUTOMIX(
        key = "automix",
        subType = SettingsSubType.TRANSITIONS_MIXING,
        titleRes = R.string.automix,
        staticKeywords = listOf("automix", "crossfade", "smart fade", "mix"),
    ),
    AUTOMIX_PERFORMANCE(
        key = "automix_performance",
        subType = SettingsSubType.TRANSITIONS_MIXING,
        titleRes = R.string.automix_performance,
        staticKeywords = listOf("automix", "cpu", "battery", "performance"),
    ),
    SKIP_SILENCE(
        key = "skip_silence",
        subType = SettingsSubType.TRANSITIONS_MIXING,
        titleRes = R.string.skip_silence,
        staticKeywords = listOf("skip silence", "silence"),
    ),
    EQUALIZER(
        key = "equalizer",
        subType = SettingsSubType.SOUND_SHAPING,
        titleRes = R.string.equalizer,
        staticKeywords = listOf("equalizer", "eq", "bass", "treble", "autoeq"),
    ),
    SPATIAL_AUDIO(
        key = "spatial_audio",
        subType = SettingsSubType.SOUND_SHAPING,
        titleRes = R.string.spatial_audio,
        staticKeywords = listOf("spatial audio", "surround", "3d"),
    ),
    PREFER_MUSIC_ONLY(
        key = "prefer_music_only",
        subType = SettingsSubType.SOUND_SHAPING,
        titleRes = R.string.prefer_music_only,
        staticKeywords = listOf("prefer music only", "video", "audio", "music video"),
    ),

    // 4. Appearance & Lyrics
    THEME(
        key = "theme",
        subType = SettingsSubType.THEME_MOTION,
        titleRes = R.string.theme,
        staticKeywords = listOf("theme", "dark mode", "light mode", "system"),
    ),
    REDUCE_ANIMATION(
        key = "reduce_animation",
        subType = SettingsSubType.THEME_MOTION,
        titleRes = R.string.reduce_animation,
        staticKeywords = listOf("reduce animation", "motion", "animation"),
    ),
    REDUCE_DYNAMIC_BLUR(
        key = "reduce_dynamic_blur",
        subType = SettingsSubType.THEME_MOTION,
        titleRes = R.string.reduce_dynamic_blur,
        staticKeywords = listOf("reduce dynamic blur", "blur", "performance"),
    ),
    LIQUID_GLASS(
        key = "liquid_glass",
        subType = SettingsSubType.LIQUID_GLASS,
        titleRes = R.string.liquid_glass,
        staticKeywords = listOf("liquid glass", "glass", "blur", "refraction", "dispersion", "tilt highlight"),
    ),
    FULL_SCREEN_COVER_ART(
        key = "full_screen_cover_art",
        subType = SettingsSubType.NOW_PLAYING_COVER_ART,
        titleRes = R.string.full_screen_cover_art,
        staticKeywords = listOf("full screen cover art", "artwork", "player", "cover"),
    ),
    LEGACY_MESH_GRADIENT(
        key = "legacy_mesh_gradient",
        subType = SettingsSubType.NOW_PLAYING_COVER_ART,
        titleRes = R.string.legacy_mesh_gradient,
        staticKeywords = listOf("legacy mesh gradient", "mesh", "background", "player"),
    ),
    ANIMATED_COVER_ART(
        key = "animated_cover_art",
        subType = SettingsSubType.NOW_PLAYING_COVER_ART,
        titleRes = R.string.animated_cover_art,
        staticKeywords = listOf("animated cover art", "canvas", "video", "spotify"),
    ),
    ANIMATED_COVER_CELLULAR(
        key = "animated_cover_cellular",
        subType = SettingsSubType.NOW_PLAYING_COVER_ART,
        titleRes = R.string.animated_cover_cellular,
        staticKeywords = listOf("animated cover", "canvas", "cellular"),
        divided = false,
    ),
    SPOTIFY_CANVAS(
        key = "spotify_canvas",
        subType = SettingsSubType.NOW_PLAYING_COVER_ART,
        titleRes = R.string.spotify_canvas,
        staticKeywords = listOf("spotify", "canvas"),
        divided = false,
    ),
    SYNCED_LYRICS(
        key = "synced_lyrics",
        subType = SettingsSubType.LYRICS,
        titleRes = R.string.synced_lyrics,
        staticKeywords = listOf("synced lyrics", "lyrics", "translation", "lrclib", "musixmatch"),
    ),
    BLUR_UNFOCUSED_LYRICS(
        key = "blur_unfocused_lyrics",
        subType = SettingsSubType.LYRICS,
        titleRes = R.string.blur_unfocused_lyrics,
        staticKeywords = listOf("blur unfocused lyrics", "lyrics", "blur"),
    ),
    LYRICS_SOURCES(
        key = "lyrics_sources",
        subType = SettingsSubType.LYRICS,
        titleRes = R.string.lyrics_sources,
        staticKeywords = listOf("lyrics sources", "lyrics", "lrclib", "musixmatch"),
    ),
    TRANSLATION_LANGUAGE(
        key = "translation_language",
        subType = SettingsSubType.LYRICS,
        titleRes = R.string.translation_language,
        staticKeywords = listOf("translation language", "lyrics", "translate"),
    ),

    // 5. Downloads
    DOWNLOAD_QUALITY(
        key = "download_quality",
        subType = SettingsSubType.DOWNLOAD_QUALITY_NETWORK,
        titleRes = R.string.download_quality,
        staticKeywords = listOf("download quality", "offline", "lossless", "quality", "downloads"),
    ),
    DOWNLOAD_WIFI_ONLY(
        key = "download_wifi_only",
        subType = SettingsSubType.DOWNLOAD_QUALITY_NETWORK,
        titleRes = R.string.download_wifi_only,
        staticKeywords = listOf("download", "wi-fi", "wifi", "cellular", "only"),
        divided = false,
    ),
    DOWNLOAD_LOCATION(
        key = "download_location",
        subType = SettingsSubType.DOWNLOAD_STORAGE_EXPORT,
        titleRes = R.string.download_location,
        staticKeywords = listOf("download location", "custom folder", "music folder", "sd card", "storage", "export"),
    ),
    EXPORT_EXISTING_DOWNLOADS(
        key = "export_existing_downloads",
        subType = SettingsSubType.DOWNLOAD_STORAGE_EXPORT,
        titleRes = R.string.export_existing_downloads,
        staticKeywords = listOf("export existing downloads", "export", "move", "copy", "custom folder", "music folder"),
    ),

    // 6. Local Music & Storage
    LOCAL_MUSIC_FOLDER(
        key = "local_music_folder",
        subType = SettingsSubType.LOCAL_AUDIO_LIBRARY,
        titleRes = R.string.local_music_folder,
        staticKeywords = listOf("local music", "folder", "offline", "files"),
    ),
    USE_ALL_AUDIO_FOLDERS(
        key = "use_all_audio_folders",
        subType = SettingsSubType.LOCAL_AUDIO_LIBRARY,
        titleRes = R.string.use_all_audio_folders,
        staticKeywords = listOf("local music", "all audio folders", "folder"),
    ),
    FILTER_NON_MUSIC_AUDIO(
        key = "filter_non_music_audio",
        subType = SettingsSubType.LOCAL_AUDIO_LIBRARY,
        titleRes = R.string.filter_non_music_audio,
        staticKeywords = listOf("filter non music", "podcast", "recording", "local music"),
    ),
    SHOW_CACHE_FOLDER(
        key = "show_cache_folder",
        subType = SettingsSubType.CACHE_STORAGE,
        titleRes = R.string.show_cache_folder,
        staticKeywords = listOf("show cache folder", "cache", "cached songs", "library", "folder"),
    ),
    SONG_CACHE_LIMIT(
        key = "song_cache_limit",
        subType = SettingsSubType.CACHE_STORAGE,
        titleRes = R.string.song_cache_limit,
        staticKeywords = listOf("song cache limit", "cache", "space", "unlimited", "storage"),
    ),
    CLEAR_SONG_CACHE(
        key = "clear_song_cache",
        subType = SettingsSubType.CACHE_STORAGE,
        titleRes = R.string.clear_song_cache,
        staticKeywords = listOf("clear song cache", "cache", "free space", "storage"),
    ),
    CLEAR_IMAGE_CACHE(
        key = "clear_image_cache",
        subType = SettingsSubType.CACHE_STORAGE,
        titleRes = R.string.clear_image_cache,
        staticKeywords = listOf("clear image cache", "cache", "artwork", "free space", "storage"),
    ),

    // 7. Data & Replay
    REPLAY(
        key = "replay",
        subType = SettingsSubType.LISTENING_INSIGHTS,
        titleRes = R.string.replay,
        staticKeywords = listOf("replay", "stats", "history", "wrapped"),
    ),
    WORK_OUT_GENRES(
        key = "work_out_genres",
        subType = SettingsSubType.LISTENING_INSIGHTS,
        titleRes = R.string.work_out_genres,
        staticKeywords = listOf("work out genres", "genre", "replay"),
    ),
    EXPORT_DATA(
        key = "export_data",
        subType = SettingsSubType.BACKUP_RESTORE,
        titleRes = R.string.export_data,
        staticKeywords = listOf("export data", "backup"),
    ),
    IMPORT_DATA(
        key = "import_data",
        subType = SettingsSubType.BACKUP_RESTORE,
        titleRes = R.string.import_data,
        staticKeywords = listOf("import data", "backup", "restore"),
    ),

    // 8. Player & Queue
    PODCASTS_ENABLED(
        key = "podcasts_enabled",
        subType = SettingsSubType.QUEUE_DISCOVERY,
        titleRes = R.string.podcasts,
        staticKeywords = listOf("podcasts", "podcast", "episodes", "episodes for later", "continue listening", "audiobooks", "hide", "off"),
    ),
    PODCAST_VIDEO_ENABLED(
        key = "podcast_video_enabled",
        subType = SettingsSubType.QUEUE_DISCOVERY,
        titleRes = R.string.podcast_video_enabled,
        staticKeywords = listOf("podcast video", "video", "audio only", "podcasts", "save data", "turn off video"),
        divided = false,
    ),
    PLAY_NEXT_ON_SWIPE(
        key = "play_next_on_swipe",
        subType = SettingsSubType.QUEUE_DISCOVERY,
        titleRes = R.string.play_next_on_swipe,
        staticKeywords = listOf("play next on swipe", "swipe", "queue"),
    ),
    DONT_REPEAT_SONGS(
        key = "dont_repeat_songs",
        subType = SettingsSubType.QUEUE_DISCOVERY,
        titleRes = R.string.dont_repeat_songs,
        staticKeywords = listOf("don't repeat songs", "repeat", "radio", "suggestions"),
    ),
    HIDE_VOLUME_BAR(
        key = "hide_volume_bar",
        subType = SettingsSubType.PLAYER_CONTROLS,
        titleRes = R.string.hide_volume_bar,
        staticKeywords = listOf("hide volume bar", "volume", "player"),
    ),
    HIDE_SONG_STATUS(
        key = "hide_song_status",
        subType = SettingsSubType.PLAYER_CONTROLS,
        titleRes = R.string.hide_song_status,
        staticKeywords = listOf("hide song status", "player", "playing from", "played by"),
    ),
    BEST_PART_BUTTON(
        key = "best_part_button",
        subType = SettingsSubType.PLAYER_CONTROLS,
        titleRes = R.string.settings_best_part,
        staticKeywords = listOf("best part", "player", "heatmap", "chorus", "highlight", "scrubber"),
    ),

    // 9. System & Performance
    HIGH_PERFORMANCE_MODE(
        key = "high_performance_mode",
        subType = SettingsSubType.DISPLAY_PERFORMANCE,
        titleRes = R.string.high_performance_mode,
        staticKeywords = listOf("high performance mode", "frame rate", "refresh rate", "hz", "battery", "smooth"),
    ),
    REFRESH_RATE(
        key = "refresh_rate",
        subType = SettingsSubType.DISPLAY_PERFORMANCE,
        titleRes = R.string.refresh_rate,
        staticKeywords = listOf("refresh rate", "hz", "frame rate"),
    ),
    APP_LANGUAGE(
        key = "app_language",
        subType = SettingsSubType.LOCALIZATION,
        titleRes = R.string.app_language,
        staticKeywords = listOf("app language", "language", "locale", "translate"),
    ),
    SMART_VERSION_ALIGNMENT(
        key = "smart_version_alignment",
        subType = SettingsSubType.ADVANCED_DIAGNOSTICS,
        titleRes = R.string.smart_version_alignment,
        staticKeywords = listOf("smart version alignment", "alignment", "sync", "waveform", "video", "audio", "skit", "intro"),
    ),
    SHOW_NERD_STATS(
        key = "show_nerd_stats",
        subType = SettingsSubType.ADVANCED_DIAGNOSTICS,
        titleRes = R.string.show_nerd_stats,
        staticKeywords = listOf("nerd stats", "debug", "bitrate", "codec"),
    ),
    SHARE_LOGS(
        key = "share_logs",
        subType = SettingsSubType.ADVANCED_DIAGNOSTICS,
        titleRes = R.string.share_logs_title,
        staticKeywords = listOf("share logs", "logs", "debug", "diagnostics", "crash", "bug", "export", "report", "troubleshooting"),
    ),

    // 10. About & Updates
    ABOUT_HERO(
        key = "about_hero",
        subType = SettingsSubType.APP_UPDATES,
        titleRes = R.string.app_name,
        staticKeywords = listOf("vibe music", "version", "logo", "about", "what's new", "changelog"),
        divided = false,
    ),
    CHECK_FOR_UPDATES(
        key = "check_for_updates",
        subType = SettingsSubType.APP_UPDATES,
        titleRes = R.string.check_for_updates,
        staticKeywords = listOf("check for updates", "update", "github", "version", "download", "apk"),
    ),
    ABOUT_DEVELOPER(
        key = "about_developer",
        subType = SettingsSubType.COMMUNITY_INFO,
        titleRes = R.string.about_developer_title,
        staticKeywords = listOf("iam4tharv", "developer", "author", "website"),
    ),
    ABOUT_COMMUNITY(
        key = "about_community",
        subType = SettingsSubType.COMMUNITY_INFO,
        titleRes = R.string.about_community_title,
        staticKeywords = listOf("community", "telegram", "updates", "group"),
    ),
    ABOUT_DONATE(
        key = "about_donate",
        subType = SettingsSubType.COMMUNITY_INFO,
        titleRes = R.string.about_donate_title,
        staticKeywords = listOf("upi", "donate", "support", "payment"),
    ),
    ABOUT_SOURCE_CODE(
        key = "about_source_code",
        subType = SettingsSubType.COMMUNITY_INFO,
        titleRes = R.string.about_source_code_title,
        staticKeywords = listOf("github", "star", "source", "code", "repository", "vibe-music"),
    ),
    ;

    /** Derived directly from [subType] so every setting row belongs to exactly one category. */
    val category: SettingsCategory
        get() = subType.category
}

/**
 * Pure search matcher shared by runtime live search and automated catalog reachability tests.
 */
object SettingsCatalogSearch {
    fun matches(query: String, tokens: Iterable<String?>): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return tokens.any { token -> token?.contains(needle, ignoreCase = true) == true }
    }

    fun matchesRow(
        spec: SettingRowId,
        query: String,
        extraTokens: List<String?> = emptyList(),
    ): Boolean {
        val allTokens = buildList {
            add(spec.key.replace('_', ' '))
            add(spec.category.key.replace('_', ' '))
            add(spec.subType.key.replace('_', ' '))
            addAll(spec.staticKeywords)
            addAll(extraTokens)
        }
        return matches(query, allTokens)
    }
}

/**
 * Runtime binding of one canonical [SettingRowId] to its current visibility, localized/dynamic
 * search tokens, and composable row renderer.
 */
internal class SettingRowBinding(
    val spec: SettingRowId,
    val visible: Boolean = true,
    val dynamicTokens: List<String?> = emptyList(),
    val content: @Composable () -> Unit,
)
