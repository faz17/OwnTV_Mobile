package tv.own.owntv.mobile.ui.screens.settings

// Routing metadata only. Values and actions still come from the original settings builders.
internal fun quickGroup(key: String): SettingsGroup? = when (key) {
    "epg_offset", "reminders", "reminder_lead", "guide_days", "catchup", "catchup_sources", "tab_SOURCES", "tab_EPG" -> SettingsGroup.SOURCES
    "theme", "accent", "focus_highlight", "fonts", "popup_size", "ui_zoom", "ambient_glow", "ambient_glow_pulse", "animations", "tab_GLASS_EFFECT" -> SettingsGroup.APPEARANCE
    "navigation", "live_opens_in", "vod_view", "browsing_lists", "guide_size", "tab_HOME", "tab_CONTENT_MENUS" -> SettingsGroup.LAYOUT
    "online_lyrics", "online_covers", "audio_back_keeps_playing", "tab_CUSTOMIZE", "tab_METADATA", "tab_THEINTRODB", "tab_OPEN_SUBTITLES" -> SettingsGroup.CONTENT
    "app_icon", "brand_accent", "app_startup", "reuse_last_profile", "settings_lock", "settings_lock_menus", "check_updates", "update_startup", "update_prereleases", "verify_mpv_certificates", "download_folder", "downloads_wifi_only", "vp_measured_stats", "vp_logging", "tab_SPORTS", "tab_LANGUAGE", "tab_NETWORK", "tab_DNS", "tab_DISPATCHARR", "RENDER_MODE", "STAGED_TRANSITION", "NAV_DIAGNOSTICS" -> SettingsGroup.APP
    "vp_live_engine", "vp_live_engine_sources", "vp_reset_live_pins", "vp_vod_engine", "vp_vod_engine_sources", "vp_reset_pins", "vp_external", "vp_vod_buffer", "vp_vod_timeout", "vp_vod_reconnects", "mobile_quality", "data_saver", "vp_ffmpeg_audio" -> SettingsGroup.PLAYER
    "vp_hw", "vp_sw_above_1080p", "vp_hdr", "vp_max_quality", "vp_tunneled", "vp_zoom", "vp_reset_zoom", "vp_afr", "vp_afr_live" -> SettingsGroup.PICTURE
    "vp_volume", "vp_reset_volume", "vp_surround", "vp_passthrough", "vp_night_mode", "vp_volume_leveling", "vp_audio_sync", "vp_output_audio_delay", "vp_reset_audio_delay", "vp_audio_lang", "vp_sub_lang", "vp_sub_style" -> SettingsGroup.SOUND
    "vp_channel_numbers", "vp_live_preview", "vp_preview_audio", "vp_timeshift", "vp_timeshift_window", "vp_timeshift_resume", "vp_live_latency", "vp_live_latency_custom", "vp_latency_sources", "vp_preroll", "vp_preroll_sources", "vp_tune_timeout", "vp_tune_timeout_sources" -> SettingsGroup.LIVE
    "vp_seek_step", "vp_rewind_step", "vp_resume", "vp_autoplay", "gesture_sensitivity", "vp_swipe_sideways_live", "vp_swipe_down", "vp_swipe_levels", "profile_history", "profile_downloads", "vp_multiview", "vp_multiview_tiles", "vp_mini", "pip_enabled", "pip_size", "pip_snap", "background_playback", "audio_on_screen_off", "audio_on_mobile_data", "audio_per_channel", "rec_destination", "rec_reserve", "rec_mobile_data", "rec_watching", "rec_pre_roll", "rec_post_roll" -> SettingsGroup.WATCHING
    else -> null
}
