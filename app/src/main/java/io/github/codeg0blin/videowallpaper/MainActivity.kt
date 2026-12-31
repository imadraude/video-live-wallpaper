package io.github.codeg0blin.videowallpaper

import android.app.WallpaperManager
import android.graphics.Point
import android.os.Build
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.SharedPreferences
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Toast
import kotlin.math.abs
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.preference.PreferenceManager
import io.github.codeg0blin.videowallpaper.R
import io.github.codeg0blin.videowallpaper.VideoWallpaperService
import io.github.codeg0blin.videowallpaper.databinding.ActivityMainBinding
import io.github.codeg0blin.videowallpaper.databinding.DialogAdvancedSettingsBinding
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout

/**
 * Lets the user pick a video, preview and adjust it, and apply the result to
 * [VideoWallpaperService] only when tapping the Set/Update Wallpaper button.
 * Live wallpapers apply to both home and lock screen simultaneously — Android
 * does not support independent live wallpapers per surface.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private lateinit var appliedConfig: WallpaperConfig
    private var selectedVideoUri: Uri? = null
    private var selectedIsGif = false

    // GIFs have their own decoder; videos use the same Media3 engine family as wallpapers.
    private lateinit var gifPreview: GifPreview
    private var showingGif = false

    // Keep a single prepared decoder for the whole preview session. Media3's
    // repeat timeline loops without VideoView's platform-level restart path.
    private var previewPlayer: ExoPlayer? = null
    private var currentSpeed: Float = VideoWallpaperService.Companion.DEFAULT_SPEED
    private var currentScalingMode: Int = VideoWallpaperService.Companion.DEFAULT_SCALING_MODE
    private var currentCropOffsetX: Float = CropPosition.DEFAULT_OFFSET
    private var currentCropOffsetY: Float = CropPosition.DEFAULT_OFFSET
    private var currentRenderMode: Int = VideoWallpaperService.DEFAULT_RENDER_MODE
    private var currentPlaybackEngine: Int = VideoWallpaperService.DEFAULT_PLAYBACK_ENGINE
    private var previewMediaWidth: Int = 0
    private var previewMediaHeight: Int = 0
    private var currentPreviewLayout: CropPosition.PreviewLayout? = null
    private var previewReady = false
    private var isDragging = false
    private var ignoreGestureUntilUp = false
    private var downTouchX = 0f
    private var downTouchY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchSlop = 0

    private val pickVideoLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) onVideoPicked(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        configurePreviewAspectRatio()
        binding.versionText.text = getString(R.string.version_format, appVersionName())

        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        gifPreview = GifPreview(binding.previewGif)
        binding.previewFrame.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyCropToPreview()
            }
        }

        appliedConfig = readAppliedConfig()
        val restoredDraft = restoreDraftFromState(savedInstanceState)
        if (!restoredDraft) {
            loadDraftFromConfig(appliedConfig)
        }

        setupCropControl()
        setupPreviewDrag()
        binding.advancedToggle.setOnClickListener { showAdvancedSettings() }
        if (restoredDraft) {
            selectedVideoUri?.let { showPreview(it) }
        } else {
            restoreSelection()
        }
        updateApplyButton()

        binding.pickButton.setOnClickListener {
            pickVideoLauncher.launch(arrayOf("video/*", "image/gif"))
        }

        binding.setWallpaperButton.setOnClickListener {
            onApplyWallpaperClicked()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_VIDEO_URI, selectedVideoUri?.toString())
        outState.putBoolean(STATE_IS_GIF, selectedIsGif)
        outState.putFloat(STATE_SPEED, currentSpeed)
        outState.putInt(STATE_SCALING_MODE, currentScalingMode)
        outState.putFloat(STATE_CROP_OFFSET_X, currentCropOffsetX)
        outState.putFloat(STATE_CROP_OFFSET_Y, currentCropOffsetY)
        outState.putInt(STATE_RENDER_MODE, currentRenderMode)
        outState.putInt(STATE_PLAYBACK_ENGINE, currentPlaybackEngine)
    }

    private fun readAppliedConfig(): WallpaperConfig = WallpaperConfig(
        videoUri = prefs.getString(VideoWallpaperService.PREF_VIDEO_URI, null)?.takeIf { it.isNotBlank() },
        isGif = prefs.getBoolean(VideoWallpaperService.PREF_SOURCE_IS_GIF, false),
        speed = prefs.getFloat(VideoWallpaperService.PREF_PLAYBACK_SPEED, VideoWallpaperService.DEFAULT_SPEED),
        scalingMode = prefs.getInt(VideoWallpaperService.PREF_SCALING_MODE, VideoWallpaperService.DEFAULT_SCALING_MODE),
        cropOffsetX = CropPosition.clampOffset(
            prefs.getFloat(VideoWallpaperService.PREF_CROP_OFFSET_X, CropPosition.DEFAULT_OFFSET)
        ),
        cropOffsetY = CropPosition.clampOffset(
            prefs.getFloat(VideoWallpaperService.PREF_CROP_OFFSET_Y, CropPosition.DEFAULT_OFFSET)
        ),
        renderMode = prefs.getInt(VideoWallpaperService.PREF_RENDER_MODE, VideoWallpaperService.DEFAULT_RENDER_MODE),
        playbackEngine = PlaybackEnginePolicy.resolve(
            prefs.getInt(VideoWallpaperService.PREF_PLAYBACK_ENGINE, VideoWallpaperService.DEFAULT_PLAYBACK_ENGINE)
        )
    )

    private fun currentDraftConfig(): WallpaperConfig = WallpaperConfig(
        videoUri = selectedVideoUri?.toString(),
        isGif = selectedIsGif,
        speed = currentSpeed,
        scalingMode = currentScalingMode,
        cropOffsetX = CropPosition.clampOffset(currentCropOffsetX),
        cropOffsetY = CropPosition.clampOffset(currentCropOffsetY),
        renderMode = currentRenderMode,
        playbackEngine = currentPlaybackEngine
    )

    private fun loadDraftFromConfig(config: WallpaperConfig) {
        selectedVideoUri = config.videoUri?.let {
            try { Uri.parse(it) } catch (e: Exception) { null }
        }
        selectedIsGif = config.isGif
        currentSpeed = config.speed
        currentScalingMode = config.scalingMode
        currentCropOffsetX = config.cropOffsetX
        currentCropOffsetY = config.cropOffsetY
        currentRenderMode = config.renderMode
        currentPlaybackEngine = config.playbackEngine
    }

    private fun restoreDraftFromState(savedInstanceState: Bundle?): Boolean {
        if (savedInstanceState == null || !savedInstanceState.containsKey(STATE_SCALING_MODE)) {
            return false
        }
        val uriString = savedInstanceState.getString(STATE_VIDEO_URI)
        val uri = uriString?.let {
            try { Uri.parse(it) } catch (e: Exception) { null }
        }
        if (uri != null && !hasPersistedReadPermission(uri)) {
            return false
        }
        selectedVideoUri = uri
        selectedIsGif = savedInstanceState.getBoolean(STATE_IS_GIF, appliedConfig.isGif)
        currentSpeed = savedInstanceState.getFloat(STATE_SPEED, appliedConfig.speed)
        currentScalingMode = savedInstanceState.getInt(STATE_SCALING_MODE, appliedConfig.scalingMode)
        currentCropOffsetX = CropPosition.clampOffset(
            savedInstanceState.getFloat(STATE_CROP_OFFSET_X, appliedConfig.cropOffsetX)
        )
        currentCropOffsetY = CropPosition.clampOffset(
            savedInstanceState.getFloat(STATE_CROP_OFFSET_Y, appliedConfig.cropOffsetY)
        )
        currentRenderMode = savedInstanceState.getInt(STATE_RENDER_MODE, appliedConfig.renderMode)
        currentPlaybackEngine = PlaybackEnginePolicy.resolve(
            savedInstanceState.getInt(STATE_PLAYBACK_ENGINE, appliedConfig.playbackEngine)
        )
        return true
    }

    private fun hasPersistedReadPermission(uri: Uri): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private fun hasUnappliedChanges(): Boolean =
        currentDraftConfig().hasChangesComparedTo(appliedConfig)

    private fun isOurWallpaperActive(): Boolean = try {
        val info = WallpaperManager.getInstance(this).wallpaperInfo ?: return false
        info.packageName == packageName &&
            info.serviceName == VideoWallpaperService::class.java.name
    } catch (e: Exception) {
        false
    }

    private fun updateApplyButton() {
        val showUpdate = WallpaperConfig.resolveApplyAction(
            isOurWallpaperActive = isOurWallpaperActive(),
            hasUnappliedChanges = hasUnappliedChanges()
        ) == WallpaperConfig.Companion.ApplyAction.UPDATE_ACTIVE_WALLPAPER
        binding.setWallpaperButton.setText(
            if (showUpdate) R.string.update_wallpaper else R.string.set_wallpaper
        )
    }

    private fun applyDraftToPrefs() {
        val draft = currentDraftConfig()
        val uriString = draft.videoUri ?: return
        val editor = prefs.edit()
        var changed = false

        if (draft.videoUri != appliedConfig.videoUri) {
            editor.putString(VideoWallpaperService.PREF_VIDEO_URI, uriString)
            changed = true
        }
        if (draft.isGif != appliedConfig.isGif || draft.videoUri != appliedConfig.videoUri) {
            editor.putBoolean(VideoWallpaperService.PREF_SOURCE_IS_GIF, draft.isGif)
            changed = true
        }
        if (draft.speed != appliedConfig.speed) {
            editor.putFloat(VideoWallpaperService.PREF_PLAYBACK_SPEED, draft.speed)
            changed = true
        }
        if (draft.scalingMode != appliedConfig.scalingMode) {
            editor.putInt(VideoWallpaperService.PREF_SCALING_MODE, draft.scalingMode)
            changed = true
        }
        if (draft.cropOffsetX != appliedConfig.cropOffsetX) {
            editor.putFloat(VideoWallpaperService.PREF_CROP_OFFSET_X, draft.cropOffsetX)
            changed = true
        }
        if (draft.cropOffsetY != appliedConfig.cropOffsetY) {
            editor.putFloat(VideoWallpaperService.PREF_CROP_OFFSET_Y, draft.cropOffsetY)
            changed = true
        }
        if (draft.renderMode != appliedConfig.renderMode) {
            editor.putInt(VideoWallpaperService.PREF_RENDER_MODE, draft.renderMode)
            changed = true
        }
        if (draft.playbackEngine != appliedConfig.playbackEngine) {
            editor.putInt(VideoWallpaperService.PREF_PLAYBACK_ENGINE, draft.playbackEngine)
            changed = true
        }
        if (!draft.isGif && previewMediaWidth > 0 && previewMediaHeight > 0) {
            val storedAspectUri = prefs.getString(VideoWallpaperService.PREF_SOURCE_ASPECT_URI, null)
            val storedAspectWidth = prefs.getInt(VideoWallpaperService.PREF_SOURCE_ASPECT_WIDTH, 0)
            val storedAspectHeight = prefs.getInt(VideoWallpaperService.PREF_SOURCE_ASPECT_HEIGHT, 0)
            if (storedAspectUri != uriString ||
                storedAspectWidth != previewMediaWidth ||
                storedAspectHeight != previewMediaHeight
            ) {
                editor
                    .putString(VideoWallpaperService.PREF_SOURCE_ASPECT_URI, uriString)
                    .putInt(VideoWallpaperService.PREF_SOURCE_ASPECT_WIDTH, previewMediaWidth)
                    .putInt(VideoWallpaperService.PREF_SOURCE_ASPECT_HEIGHT, previewMediaHeight)
                changed = true
            }
        }

        if (changed) {
            editor.apply()
        }
        appliedConfig = draft
    }

    /**
     * Keep the entire preview visible in the available area, with the exact
     * full-display aspect ratio. ConstraintLayout scales both match-constraint
     * dimensions down as needed; the main screen never requires scrolling.
     */
    @Suppress("DEPRECATION")
    private fun configurePreviewAspectRatio() {
        val (screenWidth, screenHeight) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = windowManager.maximumWindowMetrics.bounds
                bounds.width() to bounds.height()
            } else {
                val size = Point().also { windowManager.defaultDisplay.getRealSize(it) }
                size.x to size.y
            }
        if (screenWidth <= 0 || screenHeight <= 0) return
        val params = binding.previewCard.layoutParams as ConstraintLayout.LayoutParams
        params.dimensionRatio = "W,$screenWidth:$screenHeight"
        binding.previewCard.layoutParams = params
    }

    private fun showAdvancedSettings() {
        val sheet = BottomSheetDialog(this)
        val controls = DialogAdvancedSettingsBinding.inflate(layoutInflater)
        sheet.setContentView(controls.root)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        setupSpeedControl(controls)
        setupRenderModeControl(controls)
        setupPlaybackEngineControl(controls)
        sheet.show()
    }

    private fun showPreviewLoading() {
        previewReady = false
        isDragging = false
        binding.previewProgress.visibility = View.VISIBLE
        binding.noVideoText.visibility = View.GONE
        binding.setWallpaperButton.isEnabled = false
        updateCropPositionUi()
    }

    private fun showPreviewReady() {
        previewReady = true
        binding.previewProgress.visibility = View.GONE
        binding.noVideoText.visibility = View.GONE
        binding.setWallpaperButton.isEnabled = true
        updateCropPositionUi()
    }

    private fun showPreviewError() {
        previewReady = false
        isDragging = false
        binding.previewProgress.visibility = View.GONE
        binding.noVideoText.setText(R.string.error_preview_unavailable)
        binding.noVideoText.visibility = View.VISIBLE
        binding.setWallpaperButton.isEnabled = false
        updateCropPositionUi()
    }

    /** The installed app's own versionName, so the on-screen label can't drift from build.gradle.kts. */
    @Suppress("DEPRECATION")
    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: PackageManager.NameNotFoundException) {
        ""
    }

    // --- Speed control -------------------------------------------------

    /**
     * SeekBar progress (0..35) maps to speed 0.25x..2.0x in 0.05x steps,
     * with progress 15 landing exactly on 1.0x (normal speed) so the default
     * thumb position reads naturally as "no change."
     */
    private fun progressToSpeed(progress: Int): Float = 0.25f + (progress * 0.05f)
    private fun speedToProgress(speed: Float): Int = (((speed - 0.25f) / 0.05f) + 0.5f).toInt()

    private fun setupSpeedControl(controls: DialogAdvancedSettingsBinding) {
        controls.speedSeekBar.progress = speedToProgress(currentSpeed).coerceIn(0, 35)
        updateSpeedLabel(currentSpeed, controls)

        controls.speedSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val speed = progressToSpeed(progress)
                updateSpeedLabel(speed, controls)
                if (fromUser) {
                    currentSpeed = speed
                    applySpeedToPreview(speed)
                    gifPreview.setSpeed(speed)
                    updateApplyButton()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun updateSpeedLabel(speed: Float, controls: DialogAdvancedSettingsBinding) {
        controls.speedValueText.text = String.format("%.2fx", speed)
    }

    private fun applySpeedToPreview(speed: Float) {
        // Changing speed never recreates or seeks the decoder.
        previewPlayer?.setPlaybackSpeed(speed)
    }

    // --- Crop / scaling mode control ------------------------------------

    private fun setupCropControl() {
        val initialCheckedId = if (currentScalingMode == MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT) {
            binding.cropFitButton.id
        } else {
            binding.cropFillButton.id
        }
        binding.cropToggleGroup.check(initialCheckedId)

        binding.cropToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            currentScalingMode = if (checkedId == binding.cropFitButton.id) {
                MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
            } else {
                MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
            }
            applyCropToPreview()
            updateApplyButton()
        }

        binding.resetCropPositionButton.setOnClickListener {
            resetCropPosition()
        }
    }

    private fun resetCropPosition() {
        currentCropOffsetX = CropPosition.DEFAULT_OFFSET
        currentCropOffsetY = CropPosition.DEFAULT_OFFSET
        applyCropToPreview()
        updateApplyButton()
    }

    private fun setupPreviewDrag() {
        val doubleTapDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    val fillMode = currentScalingMode != MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    val layout = currentPreviewLayout
                    val canPan = previewReady && fillMode && layout != null && layout.canPan
                    if (canPan && !CropPosition.isCentered(currentCropOffsetX, currentCropOffsetY)) {
                        ignoreGestureUntilUp = true
                        isDragging = false
                        resetCropPosition()
                        return true
                    }
                    return false
                }
            }
        )

        binding.previewDragOverlay.setOnTouchListener { view, event ->
            val fillMode = currentScalingMode != MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
            val layout = currentPreviewLayout
            val canPan = previewReady && fillMode && layout != null && layout.canPan
            if (!canPan && !isDragging && !ignoreGestureUntilUp) return@setOnTouchListener false

            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                ignoreGestureUntilUp = false
            }
            if (canPan) {
                doubleTapDetector.onTouchEvent(event)
            }
            if (ignoreGestureUntilUp) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    ignoreGestureUntilUp = false
                    isDragging = false
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                return@setOnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downTouchX = event.rawX
                    downTouchY = event.rawY
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!canPan) {
                        if (isDragging) {
                            isDragging = false
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            updateCropPositionUi()
                            updateApplyButton()
                        }
                        return@setOnTouchListener false
                    }
                    if (!isDragging) {
                        val totalDx = event.rawX - downTouchX
                        val totalDy = event.rawY - downTouchY
                        val passedSlop = (layout.canPanX && abs(totalDx) > touchSlop) ||
                            (layout.canPanY && abs(totalDy) > touchSlop)
                        if (!passedSlop) return@setOnTouchListener true
                        isDragging = true
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        lastTouchX = event.rawX
                        lastTouchY = event.rawY
                        updateCropPositionUi()
                        return@setOnTouchListener true
                    }
                    val dx = event.rawX - lastTouchX
                    val dy = event.rawY - lastTouchY
                    lastTouchX = event.rawX
                    lastTouchY = event.rawY
                    if (layout.canPanX) {
                        currentCropOffsetX = CropPosition.dragOffset(
                            currentCropOffsetX, dx, layout.maxPanX
                        )
                    }
                    if (layout.canPanY) {
                        currentCropOffsetY = CropPosition.dragOffset(
                            currentCropOffsetY, dy, layout.maxPanY
                        )
                    }
                    applyPreviewTranslationOnly()
                    updateCropPositionUi()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = isDragging
                    isDragging = false
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    if (wasDragging) {
                        updateCropPositionUi()
                        updateApplyButton()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateCropPositionUi() {
        val fillMode = currentScalingMode != MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT
        val layout = currentPreviewLayout
        val canPan = previewReady && fillMode && layout != null && layout.canPan
        val centered = CropPosition.isCentered(currentCropOffsetX, currentCropOffsetY)

        binding.resetCropPositionButton.visibility =
            if (canPan && !centered) View.VISIBLE else View.INVISIBLE
        binding.resetCropPositionButton.isEnabled = canPan && !centered
        binding.positionHintText.visibility =
            if (canPan && centered && !isDragging) View.VISIBLE else View.GONE
    }

    // --- Video rendering mode -------------------------------------------

    private fun setupRenderModeControl(controls: DialogAdvancedSettingsBinding) {
        controls.renderModeToggleGroup.check(
            if (currentRenderMode == VideoWallpaperService.RENDER_MODE_EFFICIENT) {
                controls.renderEfficientButton.id
            } else {
                controls.renderCompatibleButton.id
            }
        )

        controls.renderModeToggleGroup.addOnButtonCheckedListener { _, checkedId, checked ->
            if (!checked) return@addOnButtonCheckedListener
            currentRenderMode = if (checkedId == controls.renderEfficientButton.id) {
                VideoWallpaperService.RENDER_MODE_EFFICIENT
            } else {
                VideoWallpaperService.RENDER_MODE_COMPATIBLE
            }
            updateApplyButton()
        }
    }

    // --- Video playback engine --------------------------------------------

    private fun setupPlaybackEngineControl(controls: DialogAdvancedSettingsBinding) {
        controls.playbackEngineToggleGroup.check(
            if (currentPlaybackEngine == VideoWallpaperService.PLAYBACK_ENGINE_MEDIA3) {
                controls.playbackMedia3Button.id
            } else {
                controls.playbackSystemButton.id
            }
        )
        controls.playbackEngineToggleGroup.addOnButtonCheckedListener { _, id, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            currentPlaybackEngine = if (id == controls.playbackMedia3Button.id) {
                VideoWallpaperService.PLAYBACK_ENGINE_MEDIA3
            } else {
                VideoWallpaperService.PLAYBACK_ENGINE_SYSTEM
            }
            updateApplyButton()
        }
    }

    // --- Video selection -------------------------------------------------

    private fun restoreSelection() {
        val uri = selectedVideoUri ?: return
        // Confirm we still hold permission; if not, treat as no selection.
        if (hasPersistedReadPermission(uri)) {
            showPreview(uri)
        } else {
            selectedVideoUri = null
        }
    }

    private fun onVideoPicked(uri: Uri) {
        // Persist permission so both the preview and (once applied) the
        // wallpaper service can read this file across restarts and reboots.
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            Toast.makeText(this, getString(R.string.error_file_permission), Toast.LENGTH_LONG).show()
            return
        }

        if (GifFiles.looksLikeGif(contentResolver, uri)) {
            // Validate before updating the draft, so a damaged or oversized GIF
            // never replaces a working selection.
            loadGifPreview(uri, isNewPick = true)
            return
        }

        selectedVideoUri = uri
        selectedIsGif = false
        currentCropOffsetX = CropPosition.DEFAULT_OFFSET
        currentCropOffsetY = CropPosition.DEFAULT_OFFSET
        previewMediaWidth = 0
        previewMediaHeight = 0
        showPreview(uri)
        updateApplyButton()
    }

    // --- Video & GIF preview crop -----------------------------------------

    private fun applyCropToPreview() {
        if (showingGif) {
            applyCropToGifPreview()
        } else {
            applyCropToVideoPreview()
        }
    }

    private fun computeCurrentPreviewLayout(): CropPosition.PreviewLayout? {
        val viewportWidth = binding.previewFrame.width
        val viewportHeight = binding.previewFrame.height
        if (viewportWidth <= 0 || viewportHeight <= 0 ||
            previewMediaWidth <= 0 || previewMediaHeight <= 0
        ) {
            return null
        }
        return CropPosition.computePreviewLayout(
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            mediaWidth = previewMediaWidth,
            mediaHeight = previewMediaHeight,
            offsetX = currentCropOffsetX,
            offsetY = currentCropOffsetY
        )
    }

    private fun applyPreviewTranslationOnly() {
        val layout = computeCurrentPreviewLayout() ?: return
        currentPreviewLayout = layout
        val targetView: View = if (showingGif) binding.previewGif else binding.previewVideo
        targetView.translationX = layout.translationX
        targetView.translationY = layout.translationY
    }

    private fun setPreviewViewBounds(
        view: View,
        width: Int,
        height: Int,
        translationX: Float,
        translationY: Float
    ) {
        val params = view.layoutParams as FrameLayout.LayoutParams
        val targetGravity = Gravity.CENTER
        if (params.width != width || params.height != height || params.gravity != targetGravity) {
            params.width = width
            params.height = height
            params.gravity = targetGravity
            view.layoutParams = params
        }
        view.translationX = translationX
        view.translationY = translationY
    }

    /**
     * PlayerView handles the video's dimensions, rotation and pixel aspect
     * ratio. In Fill mode with known dimensions, size the view to the exact
     * cropped content bounds and translate it so drag positioning matches
     * the OpenGL wallpaper renderer without recreating the Surface.
     */
    private fun applyCropToVideoPreview() {
        if (currentScalingMode == MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT) {
            binding.previewVideo.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setPreviewViewBounds(
                binding.previewVideo,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0f,
                0f
            )
            currentPreviewLayout = null
        } else {
            val layout = computeCurrentPreviewLayout()
            if (layout != null) {
                binding.previewVideo.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                setPreviewViewBounds(
                    binding.previewVideo,
                    layout.contentWidth,
                    layout.contentHeight,
                    layout.translationX,
                    layout.translationY
                )
                currentPreviewLayout = layout
            } else {
                binding.previewVideo.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setPreviewViewBounds(
                    binding.previewVideo,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0f,
                    0f
                )
                currentPreviewLayout = null
            }
        }
        updateCropPositionUi()
    }

    // --- GIF preview ------------------------------------------------------

    private fun applyCropToGifPreview() {
        if (currentScalingMode == MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT) {
            binding.previewGif.scaleType = ImageView.ScaleType.FIT_CENTER
            setPreviewViewBounds(
                binding.previewGif,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0f,
                0f
            )
            currentPreviewLayout = null
        } else {
            val layout = computeCurrentPreviewLayout()
            if (layout != null) {
                binding.previewGif.scaleType = ImageView.ScaleType.FIT_XY
                setPreviewViewBounds(
                    binding.previewGif,
                    layout.contentWidth,
                    layout.contentHeight,
                    layout.translationX,
                    layout.translationY
                )
                currentPreviewLayout = layout
            } else {
                binding.previewGif.scaleType = ImageView.ScaleType.CENTER_CROP
                setPreviewViewBounds(
                    binding.previewGif,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0f,
                    0f
                )
                currentPreviewLayout = null
            }
        }
        updateCropPositionUi()
    }

    /**
     * Loads [uri] as a GIF in the background. On success it updates the in-app
     * draft (resetting crop offset when [isNewPick] is true) without writing to
     * SharedPreferences; changes reach the wallpaper only when the user taps
     * Set/Update Wallpaper. On failure the previous draft and preview stay intact.
     */
    private fun loadGifPreview(uri: Uri, isNewPick: Boolean) {
        showPreviewLoading()
        gifPreview.load(contentResolver, uri) { ok ->
            if (!ok) {
                if (isNewPick) {
                    Toast.makeText(this, getString(R.string.error_gif_unusable), Toast.LENGTH_LONG).show()
                    // Give back the permission we took for a file we won't use,
                    // unless it is still referenced by the draft or active wallpaper.
                    if (uri != selectedVideoUri && uri.toString() != appliedConfig.videoUri) {
                        try {
                            contentResolver.releasePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        } catch (e: SecurityException) {
                            // Nothing to release.
                        }
                    }
                } else {
                    // Restoring a saved selection that no longer loads: treat as no selection.
                    selectedVideoUri = null
                }
                if (isNewPick && selectedVideoUri != null && selectedVideoUri != uri) {
                    // A failed new GIF must not destroy the previously selected preview.
                    showPreview(selectedVideoUri!!)
                } else {
                    showPreviewError()
                }
                return@load
            }

            selectedVideoUri = uri
            selectedIsGif = true
            if (isNewPick) {
                currentCropOffsetX = CropPosition.DEFAULT_OFFSET
                currentCropOffsetY = CropPosition.DEFAULT_OFFSET
            }
            showingGif = true
            previewMediaWidth = gifPreview.width
            previewMediaHeight = gifPreview.height

            releaseVideoPreview()
            binding.previewVideo.visibility = View.GONE
            binding.noVideoText.visibility = View.GONE
            binding.previewGif.visibility = View.VISIBLE
            applyCropToGifPreview()
            gifPreview.setSpeed(currentSpeed)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                gifPreview.start()
            }
            updateApplyButton()
            showPreviewReady()
        }
    }

    private fun showPreview(uri: Uri) {
        if (GifFiles.looksLikeGif(contentResolver, uri)) {
            loadGifPreview(uri, isNewPick = false)
        } else {
            showVideoPreview(uri)
        }
    }

    private fun releaseVideoPreview() {
        val player = previewPlayer
        previewPlayer = null
        // Detach the surface before freeing the codec, including when a GIF is selected.
        binding.previewVideo.player = null
        player?.release()
    }

    private fun showVideoPreview(uri: Uri) {
        showingGif = false
        previewMediaWidth = 0
        previewMediaHeight = 0
        gifPreview.stop()
        showPreviewLoading()
        binding.previewGif.visibility = View.GONE
        binding.previewVideo.visibility = View.VISIBLE
        releaseVideoPreview()
        applyCropToVideoPreview()

        try {
            val player = ExoPlayer.Builder(this).build()
            previewPlayer = player
            binding.previewVideo.player = player

            // Loop inside ExoPlayer's timeline. A manual seek or a MediaPlayer
            // completion/restart at every boundary can produce a visible pause.
            player.repeatMode = Player.REPEAT_MODE_ONE
            player.volume = 0f
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
            player.setPlaybackSpeed(currentSpeed)
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (previewPlayer !== player || selectedVideoUri != uri) return
                    if (playbackState == Player.STATE_READY) showPreviewReady()
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (previewPlayer !== player || selectedVideoUri != uri) return
                    if (videoSize.width <= 0 || videoSize.height <= 0) return
                    // Store the displayed (rotation-corrected) aspect for the
                    // wallpaper engine's preview/mode decisions.
                    val rotated = videoSize.unappliedRotationDegrees % 180 != 0
                    val width = if (rotated) videoSize.height else videoSize.width
                    val height = if (rotated) videoSize.width else videoSize.height
                    previewMediaWidth = width
                    previewMediaHeight = height
                    applyCropToVideoPreview()
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (previewPlayer === player && selectedVideoUri == uri) {
                        showPreviewError()
                    }
                }
            })
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            // Never decode in the background while the wallpaper picker is open.
            player.playWhenReady =
                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        } catch (e: Exception) {
            releaseVideoPreview()
            showPreviewError()
        }
    }

    private fun onApplyWallpaperClicked() {
        if (selectedVideoUri == null) {
            Toast.makeText(this, getString(R.string.select_video_first), Toast.LENGTH_SHORT).show()
            return
        }

        val action = WallpaperConfig.resolveApplyAction(
            isOurWallpaperActive = isOurWallpaperActive(),
            hasUnappliedChanges = hasUnappliedChanges()
        )
        applyDraftToPrefs()
        updateApplyButton()

        if (action == WallpaperConfig.Companion.ApplyAction.UPDATE_ACTIVE_WALLPAPER) {
            Toast.makeText(this, getString(R.string.wallpaper_updated), Toast.LENGTH_SHORT).show()
            return
        }

        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
        intent.putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(this, VideoWallpaperService::class.java)
        )

        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            Toast.makeText(this, getString(R.string.error_live_wallpaper_unavailable), Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        updateApplyButton()
        if (showingGif) {
            gifPreview.start()
        } else {
            previewPlayer?.playWhenReady = true
        }
    }

    override fun onPause() {
        super.onPause()
        isDragging = false
        ignoreGestureUntilUp = false
        gifPreview.pause()
        previewPlayer?.playWhenReady = false
    }

    override fun onDestroy() {
        isDragging = false
        ignoreGestureUntilUp = false
        gifPreview.release()
        releaseVideoPreview()
        super.onDestroy()
    }

    companion object {
        private const val STATE_VIDEO_URI = "draft_video_uri"
        private const val STATE_IS_GIF = "draft_is_gif"
        private const val STATE_SPEED = "draft_speed"
        private const val STATE_SCALING_MODE = "draft_scaling_mode"
        private const val STATE_CROP_OFFSET_X = "draft_crop_offset_x"
        private const val STATE_CROP_OFFSET_Y = "draft_crop_offset_y"
        private const val STATE_RENDER_MODE = "draft_render_mode"
        private const val STATE_PLAYBACK_ENGINE = "draft_playback_engine"
    }
}
