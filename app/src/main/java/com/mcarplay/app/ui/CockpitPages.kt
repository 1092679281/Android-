package com.mcarplay.app.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.widget.doAfterTextChanged
import com.mcarplay.app.MainActivity
import com.mcarplay.app.R
import com.mcarplay.app.SessionController
import com.mcarplay.app.bt.AutoConnectPrefs
import com.mcarplay.app.bt.CompanionWake
import com.mcarplay.app.bt.QuickConnectPrefs
import com.mcarplay.app.bt.TargetDevicePrefs
import com.mcarplay.app.carlife.CarLifeLauncher
import com.mcarplay.app.media.MediaSessionsState
import com.mcarplay.app.media.NotificationAccess
import com.mcarplay.app.service.BatteryExemption
import com.mcarplay.app.settings.DisplayPrefs
import com.mcarplay.app.settings.MediaPrefs
import com.mcarplay.app.settings.WallpaperPrefs
import com.mcarplay.app.ui.kit.SettingGroup
import com.mcarplay.app.ui.kit.SettingRow
import com.mcarplay.app.ui.kit.dp
import com.mcarplay.app.video.ProjectionAppearance
import com.mcarplay.app.video.projectionNavigationNotices

internal class CockpitPages(
    private val activity: MainActivity,
    private val container: LinearLayout,
    private val open: (Page) -> Unit,
    private val back: () -> Unit,
    private val companionAction: () -> Unit,
    private val openCarWith: () -> Unit,
    private val pickWallpaper: (Boolean) -> Unit,
    private val message: (Int) -> Unit,
) {
    enum class Page(
        val title: Int,
    ) {
        SETTINGS(R.string.main_tab_diagnostics),
        DISPLAY(R.string.main_tab_settings),
        CONNECTION(R.string.cockpit_connection),
        SOUND(R.string.cockpit_sound),
        NAVIGATION(R.string.cockpit_navigation),
        QUALITY(R.string.cockpit_quality),
        WIDGETS(R.string.cockpit_widgets),
        WALLPAPER_LIBRARY(R.string.cockpit_wallpaper_library),
        TRIP(R.string.cockpit_trip),
        PERMISSIONS(R.string.cockpit_permissions),
        ADVANCED(R.string.cockpit_advanced),
        DIAGNOSTICS(R.string.cockpit_diagnostics),
    }

    private val companion = CompanionWake(activity)
    private val dynamicRows = ArrayList<() -> Unit>()
    private var refreshVehicle = {}
    private var showingNested = false
    private var previewDark = false
    private var query = ""

    fun show(
        page: Page,
        nested: Boolean = showingNested,
    ) {
        showingNested = nested
        dynamicRows.clear()
        container.removeAllViews()
        container.isFocusableInTouchMode = true
        container.requestFocus()
        heading(page.title, nested)
        when (page) {
            Page.SETTINGS -> settings()
            Page.DISPLAY -> display()
            Page.CONNECTION -> connection()
            Page.SOUND -> sound()
            Page.NAVIGATION -> navigation()
            Page.QUALITY -> quality()
            Page.WIDGETS -> widgets()
            Page.WALLPAPER_LIBRARY -> wallpaperLibrary()
            Page.TRIP -> trip()
            Page.PERMISSIONS -> permissions()
            Page.ADVANCED, Page.DIAGNOSTICS -> Unit
        }
        refresh()
    }

    fun hide() {
        dynamicRows.clear()
        container.removeAllViews()
    }

    fun refresh() {
        dynamicRows.forEach { it() }
        container.findViewWithTag<View>("wallpaperPreview")?.invalidate()
        refreshVehicle()
    }

    fun buildVehicle(column: LinearLayout) {
        val controls = LinearLayout(activity).apply { gravity = Gravity.TOP }
        val actions =
            listOf(
                Triple(R.string.cockpit_connect, R.drawable.ic_power, R.id.ctaButton),
                Triple(R.string.cockpit_receiver, R.drawable.ic_bluetooth, R.id.btnPickTarget),
                Triple(R.string.cockpit_audio, R.drawable.ic_speaker, 0),
                Triple(R.string.cockpit_maps, R.drawable.ic_navigation, 0),
            )
        var connectLabel: TextView? = null
        actions.forEach { (title, icon, id) ->
            val control =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    minimumHeight = activity.dp(76)
                    setPaddingRelative(activity.dp(2), activity.dp(5), activity.dp(2), activity.dp(5))
                    foreground = AppCompatResources.getDrawable(activity, R.drawable.bg_ripple_circle)
                    isFocusable = true
                    contentDescription = text(title)
                    val emblem =
                        ImageView(activity).apply {
                            setImageResource(icon)
                            setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12))
                            imageTintList = ColorStateList.valueOf(activity.getColor(R.color.ui_accent_text))
                            setBackgroundResource(R.drawable.bg_icon_tile)
                        }
                    addView(emblem, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
                    val caption = label(text(title), 12f).apply { gravity = Gravity.CENTER }
                    if (id == R.id.ctaButton) connectLabel = caption
                    addView(caption, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                    setOnClickListener {
                        when (title) {
                            R.string.cockpit_audio -> open(Page.SOUND)
                            R.string.cockpit_maps -> open(Page.NAVIGATION)
                            else -> click(id)
                        }
                    }
                }
            controls.addView(control, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }

        val wallpaper = action(R.string.cockpit_wallpaper) { open(Page.DISPLAY) }
        val quality = action(R.string.cockpit_quality) { open(Page.QUALITY) }
        val target = action(R.string.cockpit_target, icon = R.drawable.ic_bluetooth) { click(R.id.btnPickTarget) }
        val trip = action(R.string.cockpit_trip, R.string.cockpit_trip_summary, icon = R.drawable.ic_navigation) { open(Page.TRIP) }
        val wallpaperThumbnail =
            object : View(activity) {
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    val config = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
                    val appearance = WallpaperPrefs.current()
                    appearance.draw(canvas, width, height, appearance.night(config == android.content.res.Configuration.UI_MODE_NIGHT_YES))
                }
            }
        quality.setTitleSize(25f)
        val groups =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                val highlights =
                    LinearLayout(activity).apply {
                        addView(
                            SettingGroup(activity).apply {
                                addView(wallpaperThumbnail, LinearLayout.LayoutParams(MATCH_PARENT, activity.dp(52)))
                                addRow(wallpaper)
                            },
                            LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginEnd = activity.dp(6) },
                        )
                        addView(
                            SettingGroup(activity).addRow(quality),
                            LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = activity.dp(6) },
                        )
                        quality.minimumHeight = activity.dp(120)
                    }
                addView(highlights, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = activity.dp(10) })
                addView(
                    SettingGroup(activity).addRow(target).addRow(trip),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = activity.dp(12)
                        bottomMargin = activity.dp(14)
                    },
                )
            }
        column.addView(groups, 0, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        refreshVehicle = {
            wallpaper.setSummary(wallpaperSummary())
            wallpaperThumbnail.invalidate()
            val sender = activeSender()
            quality.setTitle(fpsLabel(sender?.runtimeTargetFps ?: DisplayPrefs.fps(activity)))
            quality.setSummary(
                activity.getString(
                    R.string.cockpit_active_scale,
                    if (sender != null) SessionController.activeScalePercent else DisplayPrefs.scalePercent(activity),
                ),
            )
            target.setSummary(targetSummary())
            val label =
                text(
                    when {
                        sender != null -> R.string.cockpit_vehicle_disconnect
                        SessionController.sessionStarting.get() || SessionController.isSessionRunning() -> R.string.cockpit_vehicle_cancel
                        else -> R.string.cockpit_connect
                    },
                )
            connectLabel?.apply {
                if (text.toString() != label) text = label
                (parent as View).contentDescription = label
            }
        }
    }

    private fun settings() {
        val search =
            EditText(activity).apply {
                hint = text(R.string.cockpit_search)
                setSingleLine(true)
                textSize = 16f
                minimumHeight = activity.dp(52)
                setPaddingRelative(activity.dp(16), 0, activity.dp(16), 0)
                setTextColor(activity.getColor(R.color.ui_text))
                setHintTextColor(activity.getColor(R.color.ui_text_secondary))
                setBackgroundResource(R.drawable.ui_bg_field)
                inputType = android.text.InputType.TYPE_CLASS_TEXT
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setText(query)
            }
        container.addView(search, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val target =
            action(R.string.cockpit_target, icon = R.drawable.ic_bluetooth) {
                hideKeyboard()
                click(R.id.btnPickTarget)
            }
        val connection = pageLink(Page.CONNECTION, R.drawable.ic_bluetooth)
        val navigation = pageLink(Page.NAVIGATION, R.drawable.ic_navigation)
        val permissions = pageLink(Page.PERMISSIONS, R.drawable.ic_shizuku_shield)
        val sound = pageLink(Page.SOUND, R.drawable.ic_speaker)
        val quality = pageLink(Page.QUALITY, R.drawable.ic_display)
        val wallpaper = pageLink(Page.DISPLAY, R.drawable.ic_moon, R.string.cockpit_wallpaper)
        val widgets = pageLink(Page.WIDGETS, R.drawable.ic_menu_grid)
        val groups =
            listOf(
                R.string.cockpit_vehicle_services to
                    listOf(
                        entry(target, R.string.cockpit_target),
                        entry(
                            connection,
                            Page.CONNECTION.title,
                            R.string.cockpit_bt_wake,
                            R.string.cockpit_companion,
                            R.string.cockpit_carwith_auto,
                            R.string.cockpit_open_carwith,
                            R.string.cockpit_bt_mode,
                            R.string.cockpit_vehicle_profile,
                            R.string.cockpit_call_notice,
                        ),
                        entry(
                            sound,
                            Page.SOUND.title,
                            R.string.cockpit_audio_mode,
                            R.string.cockpit_audio_auto,
                            R.string.lay_album_art_sync,
                            R.string.cockpit_music,
                        ),
                    ),
                R.string.cockpit_dashboard to
                    listOf(
                        entry(
                            navigation,
                            Page.NAVIGATION.title,
                            R.string.cockpit_open_amap,
                            R.string.cockpit_location_settings,
                        ),
                        entry(quality, Page.QUALITY.title, R.string.cockpit_fps, R.string.cockpit_scale),
                        entry(
                            wallpaper,
                            R.string.cockpit_wallpaper,
                            R.string.cockpit_wallpaper_pick,
                            R.string.cockpit_wallpaper_library,
                            R.string.cockpit_wallpaper_effect,
                        ),
                        entry(widgets, Page.WIDGETS.title, R.string.cockpit_widgets_enable),
                    ),
                R.string.cockpit_support to
                    listOf(
                        entry(
                            permissions,
                            Page.PERMISSIONS.title,
                            R.string.cockpit_notifications,
                            R.string.cockpit_battery,
                            R.string.cockpit_xiaomi_background,
                        ),
                        entry(pageLink(Page.DIAGNOSTICS, R.drawable.ic_terminal), Page.DIAGNOSTICS.title),
                        entry(
                            action(R.string.cockpit_check_updates, icon = R.drawable.ic_refresh) { click(R.id.btnCheckUpdates) },
                            R.string.cockpit_check_updates,
                        ),
                        entry(pageLink(Page.ADVANCED, R.drawable.ic_tab_settings), Page.ADVANCED.title, R.string.language_title),
                    ),
            )

        fun filter() {
            groups.forEach { (_, entries) ->
                entries.forEach { (row, _) -> (row.parent as? ViewGroup)?.removeView(row) }
            }
            body.removeAllViews()
            val terms = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
            groups.forEach { (title, entries) ->
                val matches =
                    entries.filter { (_, keywords) ->
                        terms.all { term -> keywords.any { it.contains(term, ignoreCase = true) } }
                    }
                if (matches.isNotEmpty()) section(title, *matches.map { it.first }.toTypedArray(), parent = body)
            }
            if (body.childCount == 0) body.addView(label(text(R.string.cockpit_no_results), 15f, secondary = true))
        }

        search.doAfterTextChanged {
            query = it.toString()
            filter()
        }
        search.setOnEditorActionListener { _, _, _ ->
            hideKeyboard()
            true
        }
        filter()
        dynamicRows += {
            target.setSummary(targetSummary()).setValue(text(R.string.cockpit_target_switch))
            connection.setSummary(text(bluetoothMode()))
            navigation.setSummary(
                activity.getString(
                    R.string.cockpit_nav_location_summary,
                    text(if (DisplayPrefs.navigationNotices(activity)) R.string.cockpit_location_on else R.string.cockpit_location_off),
                    text(locationState()),
                ),
            )
            permissions.setSummary(
                activity.getString(R.string.cockpit_ready_summary, activity.findViewById<TextView>(R.id.readyCount).text),
            )
            sound.setSummary(text(audioMode()))
            quality.setSummary(qualitySummary())
            wallpaper.setSummary(wallpaperSummary())
            widgets.setSummary(text(widgetState()))
        }
    }

    private fun entry(
        row: SettingRow,
        vararg keywords: Int,
    ): Pair<SettingRow, List<String>> = row to keywords.map(::text)

    private fun connection() {
        val association = action(R.string.cockpit_companion) { companionAction() }
        val bluetoothModeRow =
            action(R.string.cockpit_bt_mode) {
                val choices = listOf(R.string.cockpit_bt_auto, R.string.cockpit_bt_keep_projection)
                choose(R.string.cockpit_bt_mode, choices.map(::text), choices.indexOf(bluetoothMode())) {
                    AutoConnectPrefs.setKeepProjectionOnBluetoothLoss(activity, it == 1)
                    refresh()
                }
            }
        section(
            R.string.cockpit_auto_connect,
            toggle(R.string.cockpit_bt_wake, R.string.cockpit_bt_wake_desc, AutoConnectPrefs.enabled(activity)) {
                AutoConnectPrefs.setEnabled(activity, it)
            },
            association,
            toggle(R.string.cockpit_carwith_auto, R.string.cockpit_carwith_auto_desc, AutoConnectPrefs.carWithEnabled(activity)) {
                AutoConnectPrefs.setCarWithEnabled(activity, it)
            },
            action(R.string.cockpit_open_carwith, R.string.cockpit_open_carwith_desc, action = openCarWith),
        )
        section(
            R.string.cockpit_bluetooth_calls,
            bluetoothModeRow,
            action(R.string.cockpit_bluetooth_settings) { launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
            toggle(R.string.cockpit_call_notice, R.string.cockpit_call_notice_desc, DisplayPrefs.callNotices(activity)) {
                DisplayPrefs.setCallNotices(activity, it)
            },
        )
        note(R.string.cockpit_bt_mode_desc)
        section(
            R.string.cockpit_vehicle_setup,
            action(R.string.cockpit_target, R.string.cockpit_vehicle_setup_desc) { click(R.id.btnPickTarget) },
            action(R.string.main_vehicle_title) { click(R.id.rowVehiclePreset) },
            pageLink(Page.QUALITY, R.drawable.ic_display),
        )
        dynamicRows += {
            bluetoothModeRow.setSummary(text(bluetoothMode()))
            val target = TargetDevicePrefs.get(activity)
            association.setSummary(
                when {
                    !companion.supported -> text(R.string.cockpit_companion_unavailable)
                    target == null -> text(R.string.cockpit_companion_select)
                    companion.authorized(target.address) -> activity.getString(R.string.cockpit_companion_allowed, target.name)
                    else -> text(R.string.cockpit_companion_explain)
                },
            )
        }
    }

    private fun sound() {
        val mode =
            action(R.string.cockpit_audio_mode) {
                val choices =
                    listOf(
                        R.string.cockpit_audio_auto,
                        R.string.cockpit_audio_choose,
                        R.string.cockpit_audio_projection,
                        R.string.cockpit_audio_video_only,
                    )
                choose(R.string.cockpit_audio_mode, choices.map(::text), choices.indexOf(audioMode())) { index ->
                    when (choices[index]) {
                        R.string.cockpit_audio_auto -> QuickConnectPrefs.selectAutoMatch(activity)
                        R.string.cockpit_audio_choose -> QuickConnectPrefs.askNextTime(activity)
                        R.string.cockpit_audio_projection -> QuickConnectPrefs.remember(activity, true)
                        else -> QuickConnectPrefs.remember(activity, false)
                    }
                    refresh()
                }
            }
        val state = status(R.string.cockpit_audio_state)
        section(R.string.cockpit_audio_output, mode, state)
        note(R.string.cockpit_audio_auto_desc)
        section(
            R.string.cockpit_music,
            toggle(R.string.lay_album_art_sync, R.string.cockpit_album_desc, MediaPrefs.syncAlbumArt(activity)) {
                MediaPrefs.setSyncAlbumArt(activity, it)
            },
            action(R.string.cockpit_notifications) { click(R.id.btnNotificationAccess) },
        )
        dynamicRows += {
            mode.setSummary(text(audioMode()))
            state.setSummary(text(audioStatus()))
        }
    }

    private fun navigation() {
        val state = status(R.string.cockpit_navigation_status)
        section(
            R.string.cockpit_navigation_sync,
            state,
            toggle(R.string.cockpit_navigation_card, R.string.cockpit_navigation_card_desc, DisplayPrefs.navigationNotices(activity)) {
                DisplayPrefs.setNavigationNotices(activity, it)
                refresh()
            },
            action(R.string.cockpit_open_amap) {
                val intent = activity.packageManager.getLaunchIntentForPackage("com.autonavi.minimap")
                if (intent == null || !launch(intent)) message(R.string.cockpit_amap_missing)
            },
        )
        val location =
            action(R.string.cockpit_location_settings, R.string.cockpit_location_settings_desc) {
                launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        section(R.string.cockpit_location, location)
        dynamicRows += {
            state.setSummary(navigationStatus())
            location.setValue(text(locationState()))
        }
    }

    private fun quality() {
        val fps =
            action(R.string.cockpit_fps) {
                val options = listOf(30, 60)
                choose(R.string.cockpit_fps, options.map(::fpsLabel), options.indexOf(DisplayPrefs.fps(activity))) {
                    DisplayPrefs.setFps(activity, options[it])
                    refresh()
                }
            }
        val scale =
            action(R.string.cockpit_scale) {
                val options = (DisplayPrefs.SCALE_MIN..DisplayPrefs.SCALE_MAX step DisplayPrefs.SCALE_STEP).toList()
                choose(R.string.cockpit_scale, options.map(::scaleLabel), options.indexOf(DisplayPrefs.scalePercent(activity))) {
                    DisplayPrefs.setScalePercent(activity, options[it])
                    refresh()
                }
            }
        section(R.string.cockpit_quality, fps, scale)
        note(R.string.cockpit_applies_next)
        val active = status(R.string.cockpit_active_quality)
        section(R.string.cockpit_lacrosse_display, active)
        note(R.string.cockpit_lacrosse_display_desc)
        dynamicRows += {
            val sender = activeSender()
            active.setSummary(
                if (sender != null) {
                    activity.getString(R.string.cockpit_quality_summary, sender.runtimeTargetFps, SessionController.activeScalePercent)
                } else {
                    text(R.string.cockpit_active_quality_waiting)
                },
            )
            fps.setValue(fpsLabel(DisplayPrefs.fps(activity)))
            scale.setValue(scaleLabel(DisplayPrefs.scalePercent(activity)))
        }
    }

    private fun display() {
        val mode =
            action(R.string.cockpit_wallpaper_mode) {
                val options = ProjectionAppearance.Mode.entries
                choose(R.string.cockpit_wallpaper_mode, options.map { text(wallpaperMode(it)) }, WallpaperPrefs.current().mode.ordinal) {
                    val selected = options[it]
                    WallpaperPrefs.setMode(activity, selected)
                    if (selected != ProjectionAppearance.Mode.SYSTEM) previewDark = selected == ProjectionAppearance.Mode.DARK
                    show(Page.DISPLAY)
                }
            }
        section(
            R.string.cockpit_display_background,
            mode,
            toggle(R.string.cockpit_wallpaper_show, R.string.cockpit_wallpaper_show_desc, WallpaperPrefs.current().wallpaperVisible) {
                WallpaperPrefs.setVisible(activity, it)
                refresh()
            },
            pageLink(Page.QUALITY, R.drawable.ic_display),
            pageLink(Page.WIDGETS, R.drawable.ic_menu_grid),
        )

        val preview =
            object : View(activity) {
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    WallpaperPrefs.current().copy(wallpaperVisible = true).draw(canvas, width, height, previewDark)
                }
            }.apply {
                background = GradientDrawable().apply { cornerRadius = activity.dp(14).toFloat() }
                clipToOutline = true
                contentDescription = text(R.string.cockpit_wallpaper_preview)
                tag = "wallpaperPreview"
            }
        val segment =
            LinearLayout(activity).apply {
                setBackgroundResource(R.drawable.bg_segment)
                setPadding(activity.dp(3), activity.dp(3), activity.dp(3), activity.dp(3))
            }
        listOf(R.string.cockpit_wallpaper_light, R.string.cockpit_wallpaper_dark).forEachIndexed { index, title ->
            val dark = index == 1
            val option =
                label(text(title), 14f).apply {
                    isSelected = dark == previewDark
                    setBackgroundResource(if (isSelected) R.drawable.bg_segment_sel else android.R.color.transparent)
                    minimumHeight = activity.dp(48)
                    gravity = Gravity.CENTER
                    setPaddingRelative(activity.dp(6), activity.dp(5), activity.dp(6), activity.dp(5))
                    isFocusable = true
                    setOnClickListener {
                        previewDark = dark
                        show(Page.DISPLAY)
                    }
                }
            segment.addView(option, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val photoState = status(if (previewDark) R.string.cockpit_wallpaper_dark else R.string.cockpit_wallpaper_light)
        val card = section(R.string.cockpit_wallpaper_preview)
        card.addView(
            segment,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(8))
            },
        )
        card.addView(
            preview,
            LinearLayout.LayoutParams(MATCH_PARENT, activity.dp(117)).apply {
                setMargins(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(8))
            },
        )
        card.addRow(photoState)
        val effects =
            action(R.string.cockpit_wallpaper_effect) {
                val steps = (50..100 step 10).toList()
                val current = WallpaperPrefs.current().brightness(previewDark)
                choose(R.string.cockpit_wallpaper_brightness, steps.map(::scaleLabel), steps.indexOf(current)) {
                    WallpaperPrefs.setBrightness(activity, previewDark, steps[it])
                    refresh()
                }
            }
        card.addRow(effects)
        card.addRow(pageLink(Page.WALLPAPER_LIBRARY, R.drawable.ic_moon))
        val reset =
            action(R.string.cockpit_wallpaper_reset) {
                WallpaperPrefs.useBuiltIn(activity, previewDark) { success ->
                    if (!activity.isDestroyed) {
                        if (success) refresh() else message(R.string.cockpit_wallpaper_failed)
                    }
                }
            }
        card.addRow(reset)

        dynamicRows += {
            mode.setSummary(wallpaperSummary())
            val appearance = WallpaperPrefs.current()
            effects.setValue(scaleLabel(appearance.brightness(previewDark)))
            val custom = (if (previewDark) appearance.darkPhoto else appearance.lightPhoto) != null
            photoState.setSummary(text(if (custom) R.string.cockpit_wallpaper_custom else R.string.cockpit_wallpaper_builtin))
            reset.visibility = if (custom) View.VISIBLE else View.GONE
        }
    }

    private fun wallpaperLibrary() {
        val names = listOf(R.string.cockpit_wallpaper_ocean, R.string.cockpit_wallpaper_jade, R.string.cockpit_wallpaper_graphite)
        val palettes =
            ProjectionAppearance.Palette.entries.mapIndexed { index, palette ->
                action(names[index]) {
                    WallpaperPrefs.useBuiltIn(activity, previewDark, palette) { success ->
                        if (!activity.isDestroyed && !activity.isFinishing) {
                            if (success) {
                                message(R.string.cockpit_wallpaper_applied)
                                refresh()
                            } else {
                                message(R.string.cockpit_wallpaper_failed)
                            }
                        }
                    }
                }
            }
        section(R.string.cockpit_wallpaper_builtin, *palettes.toTypedArray())
        section(R.string.cockpit_wallpaper_custom, action(R.string.cockpit_wallpaper_pick) { pickWallpaper(previewDark) })
        dynamicRows += {
            palettes.forEachIndexed { index, row ->
                row.setValue(text(R.string.cockpit_selected).takeIf { index == WallpaperPrefs.current().palette.ordinal })
            }
        }
    }

    private fun widgets() {
        section(
            R.string.cockpit_widgets,
            toggle(R.string.cockpit_widgets_enable, R.string.cockpit_widgets_desc, DisplayPrefs.projectedDashboard(activity)) {
                DisplayPrefs.setProjectedDashboard(activity, it)
                refresh()
            },
        )
    }

    private fun trip() {
        val music = status(R.string.cockpit_playing)
        val navigation = action(R.string.cockpit_navigation_status) { open(Page.NAVIGATION) }
        section(
            R.string.cockpit_trip,
            music,
            navigation,
            action(R.string.cockpit_open_weather) {
                val intent = activity.packageManager.getLaunchIntentForPackage("com.miui.weather2")
                if (intent == null || !launch(intent)) message(R.string.cockpit_weather_unavailable)
            },
        )
        dynamicRows += {
            val playing = MediaSessionsState.nowPlaying
            music.setSummary(
                listOfNotNull(playing?.title, playing?.artist).joinToString(" · ").ifBlank { text(R.string.cockpit_music_idle) },
            )
            navigation.setSummary(navigationStatus())
        }
    }

    private fun permissions() {
        val notifications = action(R.string.cockpit_notifications) { click(R.id.btnNotificationAccess) }
        val xiaomi = action(R.string.cockpit_xiaomi_check, action = openCarWith)
        val background =
            action(R.string.cockpit_xiaomi_background, R.string.cockpit_xiaomi_background_desc) {
                CarLifeLauncher.openBackgroundStartSettings(activity)
            }
        val battery =
            action(R.string.cockpit_battery) {
                if (!BatteryExemption.openSettings(activity)) launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
            }
        section(
            R.string.cockpit_permissions,
            action(R.string.cockpit_app_permissions) { launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())) },
            notifications,
            battery,
            action(R.string.cockpit_companion) { open(Page.CONNECTION) },
        )
        section(R.string.cockpit_open_carwith, xiaomi, background)
        dynamicRows += {
            xiaomi.setSummary(
                text(
                    if (CarLifeLauncher.isAvailable(
                            activity,
                        )
                    ) {
                        R.string.cockpit_xiaomi_components_ready
                    } else {
                        R.string.cockpit_xiaomi_components_missing
                    },
                ),
            )
            background.setValue(
                text(
                    CarLifeLauncher.backgroundStartAllowed(activity)?.let(::permissionState) ?: R.string.cockpit_xiaomi_permission_unknown,
                ),
            )
            notifications.setSummary(text(permissionState(NotificationAccess.isGrantedInSettings(activity))))
            battery.setSummary(text(permissionState(BatteryExemption.isExempt(activity) == true)))
        }
    }

    private fun section(
        title: Int,
        vararg rows: SettingRow,
        parent: LinearLayout = container,
    ): SettingGroup {
        parent.addView(
            label(text(title), 13f, secondary = true).apply {
                setPaddingRelative(activity.dp(6), activity.dp(19), activity.dp(6), activity.dp(7))
                isAccessibilityHeading = true
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        return SettingGroup(activity).also { group ->
            rows.forEach(group::addRow)
            parent.addView(group, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun heading(
        title: Int,
        nested: Boolean,
    ) {
        val bar =
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, activity.dp(8), 0, activity.dp(16))
            }
        if (nested) {
            val button =
                ImageView(activity).apply {
                    setImageResource(R.drawable.ic_chev_left)
                    imageTintList = ColorStateList.valueOf(activity.getColor(R.color.ui_accent_text))
                    setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12))
                    contentDescription = text(R.string.cockpit_back)
                    isFocusable = true
                    foreground = AppCompatResources.getDrawable(activity, R.drawable.bg_ripple_circle)
                    setOnClickListener { back() }
                }
            bar.addView(button, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
        }
        val heading =
            label(text(title), if (nested) 24f else 34f).apply {
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                letterSpacing = -0.02f
                isAccessibilityHeading = true
            }
        bar.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        container.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun pageLink(
        page: Page,
        icon: Int,
        title: Int = page.title,
    ): SettingRow =
        action(title, icon = icon) {
            hideKeyboard()
            open(page)
        }

    private fun action(
        title: Int,
        description: Int? = null,
        icon: Int? = null,
        action: () -> Unit,
    ): SettingRow =
        SettingRow(activity).setTitle(text(title)).setSummary(description?.let(::text)).showChevron().onClick(action).apply {
            if (icon != null) setIcon(icon)
        }

    private fun toggle(
        title: Int,
        description: Int,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): SettingRow = SettingRow(activity).setTitle(text(title)).setSummary(text(description)).asSwitch(checked, onChange)

    private fun status(title: Int): SettingRow = SettingRow(activity).setTitle(text(title)).asStatus()

    private fun note(text: Int) {
        container.addView(
            label(text(text), 13f, secondary = true).apply {
                setPaddingRelative(activity.dp(6), activity.dp(10), activity.dp(6), 0)
            },
        )
    }

    private fun label(
        content: String,
        size: Float,
        secondary: Boolean = false,
    ): TextView =
        TextView(activity).apply {
            text = content
            textSize = size
            setTextColor(activity.getColor(if (secondary) R.color.ui_text_secondary else R.color.ui_text))
        }

    private fun choose(
        title: Int,
        options: List<String>,
        selected: Int,
        onChosen: (Int) -> Unit,
    ) {
        AlertDialog
            .Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(options.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                onChosen(which)
            }.setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun targetSummary(): String {
        val target = TargetDevicePrefs.get(activity) ?: return text(R.string.cockpit_target_auto)
        val state =
            when {
                SessionController.videoSender?.isRunning == true -> R.string.cockpit_vehicle_connected
                SessionController.sessionStarting.get() -> R.string.cockpit_vehicle_connecting
                else -> R.string.cockpit_vehicle_waiting
            }
        return activity.getString(R.string.cockpit_target_state, target.name, text(state))
    }

    private fun audioMode(): Int =
        when {
            QuickConnectPrefs.autoMatch(activity) -> R.string.cockpit_audio_auto
            QuickConnectPrefs.lastAudioEnabled(activity) == true -> R.string.cockpit_audio_projection
            QuickConnectPrefs.lastAudioEnabled(activity) == false -> R.string.cockpit_audio_video_only
            else -> R.string.cockpit_audio_choose
        }

    private fun bluetoothMode(): Int =
        if (AutoConnectPrefs.keepProjectionOnBluetoothLoss(activity)) R.string.cockpit_bt_keep_projection else R.string.cockpit_bt_auto

    private fun activeSender() = SessionController.videoSender?.takeIf { it.isRunning && it.framesSentTotal > 0 }

    private fun locationState(): Int =
        if (activity.getSystemService(LocationManager::class.java)?.isLocationEnabled == true) {
            R.string.cockpit_location_on
        } else {
            R.string.cockpit_location_off
        }

    private fun audioStatus(): Int =
        when {
            SessionController.audioSender?.isRunning == true -> R.string.cockpit_audio_streaming
            SessionController.videoSender?.isRunning != true -> R.string.cockpit_audio_disconnected
            SessionController.audioEnabledForSession -> R.string.cockpit_audio_inactive
            else -> R.string.cockpit_audio_video_only
        }

    private fun navigationStatus(): String =
        projectionNavigationNotices.currentNotice()?.let { activity.getString(R.string.cockpit_nav_provider, it.provider) }
            ?: text(R.string.cockpit_navigation_waiting)

    private fun widgetState(): Int =
        if (DisplayPrefs.projectedDashboard(activity)) R.string.cockpit_widgets_on else R.string.cockpit_widgets_off

    private fun permissionState(allowed: Boolean): Int = if (allowed) R.string.cockpit_enabled else R.string.cockpit_not_enabled

    private fun qualitySummary(): String =
        activity.getString(R.string.cockpit_quality_summary, DisplayPrefs.fps(activity), DisplayPrefs.scalePercent(activity))

    private fun fpsLabel(fps: Int): String = activity.getString(R.string.cockpit_fps_value, fps)

    private fun scaleLabel(scale: Int): String = activity.getString(R.string.cockpit_scale_value, scale)

    private fun wallpaperSummary(): String =
        text(
            if (WallpaperPrefs.current().wallpaperVisible) {
                wallpaperMode(WallpaperPrefs.current().mode)
            } else {
                R.string.cockpit_widgets_off
            },
        )

    private fun wallpaperMode(mode: ProjectionAppearance.Mode): Int =
        when (mode) {
            ProjectionAppearance.Mode.SYSTEM -> R.string.cockpit_wallpaper_system
            ProjectionAppearance.Mode.LIGHT -> R.string.cockpit_wallpaper_fixed_light
            ProjectionAppearance.Mode.DARK -> R.string.cockpit_wallpaper_fixed_dark
        }

    private fun packageUri(): Uri = Uri.fromParts("package", activity.packageName, null)

    private fun launch(intent: Intent): Boolean = runCatching { activity.startActivity(intent) }.isSuccess

    private fun hideKeyboard() {
        activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(container.windowToken, 0)
    }

    private fun click(id: Int) {
        activity.findViewById<View>(id).performClick()
    }

    private fun text(resource: Int): String = activity.getString(resource)
}
