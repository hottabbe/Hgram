package tw.nekomimi.nekogram.settings;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.IntConsumer;

import xyz.nextalone.nagram.hgram.HgramHapticCapabilities;
import xyz.nextalone.nagram.hgram.HgramHapticEffect;
import xyz.nextalone.nagram.hgram.HgramHapticProfile;
import xyz.nextalone.nagram.hgram.HgramHapticTrack;
import xyz.nextalone.nagram.hgram.HgramHapticTrack.Step;
import xyz.nextalone.nagram.hgram.HgramHaptics;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.telegram.messenger.AndroidUtilities.dp;

/** Edits a private draft; only the footer's Save action writes the profile. */
final class HgramTactileStudio {
    private static final int MIN_STRENGTH = 5;
    private static final int MAX_STRENGTH = 100;
    private static final int MIN_DURATION = HgramHapticTrack.MIN_DURATION_MS;
    private static final int MAX_DURATION = HgramHapticTrack.MAX_DURATION_MS;
    private static final int STEP_COUNT = HgramHapticProfile.CUSTOM_STEP_COUNT;
    private static final int CUSTOM = HgramHapticProfile.CUSTOM_PATTERN;
    private static final int RECORD_IDLE_MS = 850;
    private static final int HERO_HEIGHT = 120;
    /** Sampling crosses the vibrator HAL, so a drag re-samples at ~25 Hz and morphs in between. */
    private static final int SAMPLE_INTERVAL_MS = 40;

    private static final int[] RHYTHM_NAMES = {
            R.string.HgramTactileSingle, R.string.HgramTactileDouble,
            R.string.HgramTactileTriple, R.string.HgramTactileCustom
    };
    private static final String[] RHYTHM_MARKS = {"•", "••", "•••", "✦"};
    private static final HgramHapticEffect[] EFFECTS = HgramHapticEffect.values();

    private final Context context;
    private final String place;
    private final Runnable onSaved;
    private final StudioSheet sheet;
    private final SheetLayout root;
    private final LinearLayout body;
    private final StudioScrollView scroll;
    private final int textColor;
    private final int mutedColor;
    private final int background;
    private final int surface;
    private final int accent;
    private final int scopeColor;
    private final int scopeAccent;
    private final boolean systemOff;

    private final LinearLayout[] typeCards = new LinearLayout[EFFECTS.length];
    private final TextView[] typeNames = new TextView[EFFECTS.length];
    private final Glyph[] typeGlyphs = new Glyph[EFFECTS.length];
    private final TextView[] rhythmButtons = new TextView[RHYTHM_NAMES.length];
    private final StepPad[] stepButtons = new StepPad[STEP_COUNT];
    private final int[] recorded = new int[STEP_COUNT];
    private final Runnable finishRecording = () -> stopRecording(true);
    private final Runnable refreshBackend = this::updateBackend;
    private final Runnable commitWaveRunnable = this::commitWave;

    /** The full unsaved profile, and the pulse currently shown on the tuning pad. */
    private HgramHapticProfile profile;
    private HgramHapticProfile draft;
    private TrackControls trackControls;
    private HorizontalScrollView effectStrip;
    private LinearLayout rhythmPanel;
    private FrameLayout hero;
    private HgramTactileWaveView wave;
    private TextView heroSummary;
    private TextView backendLabel;
    private TextView padButton;
    private TextView preciseButton;
    private LinearLayout padLayout;
    private TuningPad pad;
    private LinearLayout preciseLayout;
    private Slider strengthSlider;
    private Slider durationSlider;
    private Slider gapSlider;
    private LinearLayout sequencer;
    private TextView tapButton;
    private LinearLayout footer;
    private int footerInsetBottom;
    private ValueAnimator recoil;
    private boolean exact;
    private boolean saved;
    private boolean wavePending;
    private boolean waveMorph;
    private int recordedCount;
    private long recordStart;
    private long lastSampleAt;

    static BottomSheet create(Context context, Theme.ResourcesProvider provider, String place,
                              CharSequence title, Runnable onSaved) {
        return new HgramTactileStudio(context, provider, place, title, onSaved).sheet;
    }

    static String summary(String place, HgramHapticProfile profile) {
        final HgramHapticProfile shown = profile != null ? profile : HgramHapticProfile.of(place);
        if (shown.track != null) {
            return resolveFormat(R.string.HgramTrackSummary, shown.track.size(),
                    HgramHapticTrack.MAX_STEPS, shown.track.durationMs());
        }
        return resolveFormat(R.string.HgramTactileSummary, effectName(shown),
                shown.strengthPercent(), resolve(RHYTHM_NAMES[rhythmIndex(shown)]));
    }

    private HgramTactileStudio(Context context, Theme.ResourcesProvider provider, String place,
                               CharSequence title, Runnable onSaved) {
        this.context = context;
        this.place = place;
        this.onSaved = onSaved;
        profile = HgramHapticProfile.of(place).copy();
        draft = profile;
        textColor = Theme.getColor(Theme.key_dialogTextBlack, provider);
        mutedColor = Theme.getColor(Theme.key_dialogTextGray3, provider);
        background = Theme.getColor(Theme.key_dialogBackground, provider);
        accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueButton, provider);
        surface = ColorUtils.blendARGB(background, textColor, .07f);
        // Contrasting scope card: near-black on light themes, slightly lifted on dark ones.
        scopeColor = ColorUtils.calculateLuminance(background) < .2f
                ? ColorUtils.blendARGB(background, Color.WHITE, .09f)
                : ColorUtils.blendARGB(background, Color.BLACK, .83f);
        scopeAccent = ColorUtils.blendARGB(accent, Color.WHITE, .37f);
        systemOff = !HgramHapticCapabilities.detect(context).systemHapticsEnabled;

        root = new SheetLayout(context);
        sheet = new StudioSheet(context, provider, root, background);
        sheet.setCustomView(root);
        sheet.setOnHideListener(dialog -> {
            stopRecording(false);
            wave.removeCallbacks(commitWaveRunnable);
            if (hero != null) {
                hero.removeCallbacks(refreshBackend);
            }
            if (recoil != null) {
                recoil.cancel();
            }
        });
        addHeader(title);
        scroll = new StudioScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        body = column();
        body.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(body, new ScrollView.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        addHero();
        if (systemOff) {
            add(body, label(R.string.HgramHapticSystemOff, 13, mutedColor), 10);
        } else if (!HgramHaptics.isEnabled()) {
            add(body, label(R.string.HgramTrackMuted, 13, mutedColor), 10);
        }
        trackControls = new TrackControls();
        addCharacterPicker();
        add(body, trackControls.pauseSlider, 8);
        addTuning();
        addRhythm();
        addFooter();
        applyFooterInsets();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            footerInsetBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            applyFooterInsets();
            return insets;
        });
        trackControls.select(profile.track, 0, false);
    }

    private void addHeader(CharSequence title) {
        View handle = new View(context);
        handle.setBackground(round(3, ColorUtils.setAlphaComponent(textColor, 67)));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.topMargin = dp(8);
        root.addView(handle, handleParams);

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(16), dp(4), dp(8), dp(4));
        header.setMinimumHeight(dp(56));
        root.addView(header, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        LinearLayout titles = column();
        header.addView(titles, weighted(WRAP_CONTENT, 0));
        TextView event = label(0, 18, textColor);
        event.setTypeface(AndroidUtilities.bold());
        event.setIncludeFontPadding(false);
        event.setText(title);
        event.setMaxLines(2);
        event.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(event, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        TextView reset = button(R.string.HgramHapticReset, 14);
        reset.setTextColor(accent);
        reset.setPadding(dp(10), 0, dp(10), 0);
        header.addView(reset, new LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)));
        reset.setOnClickListener(v -> {
            stopRecording(false);
            beginReflow();
            profile = HgramHapticProfile.defaults(place);
            trackControls.inactive = null;
            trackControls.select(null, 0, true);
        });

        TextView close = button(R.string.Cancel, 14);
        close.setPadding(dp(8), 0, dp(8), 0);
        header.addView(close, new LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)));
        close.setOnClickListener(v -> sheet.dismiss());
    }

    private void addHero() {
        hero = new FrameLayout(context) {
            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName("android.widget.Button");
            }
        };
        hero.setBackground(round(20, scopeColor));
        hero.setForeground(selector(20, Color.TRANSPARENT, ColorUtils.setAlphaComponent(scopeAccent, 47)));
        hero.setFocusable(true);
        hero.setOnClickListener(v -> preview());
        // The card has an explicit height: a wrap-content chain inside the capped scroll
        // previously collapsed it to nothing on short windows.
        body.addView(hero, new LinearLayout.LayoutParams(MATCH_PARENT, dp(HERO_HEIGHT)));

        wave = new HgramTactileWaveView(context);
        wave.setAccent(scopeAccent);
        wave.setScope(true);
        wave.setScopeInsets(dp(40), dp(10));
        hero.addView(wave, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));

        LinearLayout tags = row();
        tags.setGravity(Gravity.TOP);
        tags.setPadding(dp(10), dp(10), dp(10), 0);
        hero.addView(tags, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP));

        heroSummary = badge(Color.WHITE);
        heroSummary.setMaxLines(1);
        heroSummary.setEllipsize(TextUtils.TruncateAt.END);
        tags.addView(heroSummary, weighted(WRAP_CONTENT, 0));
        backendLabel = badge(scopeAccent);
        backendLabel.setMaxEms(10);
        backendLabel.setMaxLines(1);
        backendLabel.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams backendParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
        backendParams.setMarginStart(dp(6));
        tags.addView(backendLabel, backendParams);
    }

    private TextView badge(int color) {
        TextView view = label(0, 12, color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(8), dp(5), dp(8), dp(5));
        view.setBackground(round(14, ColorUtils.setAlphaComponent(color, 36)));
        return view;
    }

    private final class TrackControls {
        private final LinearLayout panel = column();
        private final TextView pulseMode;
        private final TextView trackMode;
        private final HorizontalScrollView strip = new HorizontalScrollView(context);
        private final TextView[] buttons = new TextView[HgramHapticTrack.MAX_STEPS];
        private final TextView append;
        private final TextView earlier;
        private final TextView later;
        private final TextView remove;
        private final TextView record;
        private final TextView instructions;
        private final Slider pauseSlider;
        private HgramHapticTrack inactive;
        private int index;
        private int pause;
        private boolean recording;
        private long previousEnd;

        TrackControls() {
            LinearLayout mode = row();
            add(body, mode, 10);
            pulseMode = addSegment(mode, R.string.HgramTrackPulse, 0);
            trackMode = addSegment(mode, R.string.HgramTrackMode, 6);
            pulseMode.setOnClickListener(v -> {
                if (profile.track == null) return;
                inactive = profile.track;
                select(null, 0, true);
            });
            trackMode.setOnClickListener(v -> {
                if (profile.track != null) return;
                stopRecording(false);
                select(inactive != null ? inactive : new HgramHapticTrack(
                        new Step(profile.effect, profile.strengthPercent(), profile.durationMs, 0)), 0, true);
            });
            add(body, panel, 12);
            add(panel, heading(R.string.HgramTrackPresets), 0);
            LinearLayout presets = row();
            add(panel, presets, 6);
            preset(presets, R.string.HgramTrackEcho, HgramHapticTrack.Preset.ECHO);
            preset(presets, R.string.HgramTrackWave, HgramHapticTrack.Preset.WAVE);
            preset(presets, R.string.HgramTrackAccent, HgramHapticTrack.Preset.ACCENT);

            add(panel, heading(R.string.HgramTrackSteps), 12);
            strip.setHorizontalScrollBarEnabled(false);
            strip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            strip.setOnTouchListener((v, event) -> {
                holdParentIntercept(v, event);
                return false;
            });
            LinearLayout steps = row();
            strip.addView(steps, new HorizontalScrollView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
            add(panel, strip, 6);
            for (int i = 0; i < buttons.length; i++) {
                int position = i;
                buttons[i] = stepButton(steps);
                buttons[i].setOnClickListener(v -> select(profile.track, position, true));
            }
            append = stepButton(steps);
            append.setText("＋");
            append.setTextSize(22);
            append.setContentDescription(text(R.string.HgramTrackAdd));
            append.setOnClickListener(v -> {
                Step next = new Step(draft.effect, draft.strengthPercent(), draft.durationMs, 60);
                HgramHapticTrack track = profile.track.append(next);
                select(track, track.size() - 1, true);
            });

            LinearLayout actions = row();
            actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            add(panel, actions, 6);
            earlier = arrow(actions, "←", R.string.HgramTrackEarlier, -1);
            later = arrow(actions, "→", R.string.HgramTrackLater, 1);
            remove = addSegment(actions, R.string.HgramTrackRemove, 6);
            remove.setOnClickListener(v -> {
                HgramHapticTrack track = profile.track.remove(index);
                select(track, Math.min(index, track.size() - 1), true);
            });
            record = addSegment(actions, R.string.HgramTrackRecord, 6);
            record.setOnClickListener(v -> {
                recording = !recording;
                previousEnd = 0;
                syncRecording();
                if (recording) {
                    typeCards[0].post(() -> scroll.smoothScrollTo(0, panel.getTop()));
                }
            });
            instructions = label(0, 14, accent);
            instructions.setText(text(R.string.HgramTrackRecording, HgramHapticTrack.MAX_PAUSE_MS));
            instructions.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            add(panel, instructions, 8);
            pauseSlider = new Slider(R.string.HgramTrackPause, 0, HgramHapticTrack.MAX_PAUSE_MS,
                    false, value -> pause = value);
        }

        private TextView stepButton(LinearLayout steps) {
            TextView button = button(0, 13);
            button.setMinWidth(dp(52));
            button.setMinHeight(dp(52));
            button.setPadding(dp(12), dp(6), dp(12), dp(6));
            button.setBackground(selector(14, surface, ColorUtils.setAlphaComponent(accent, 44)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
            params.setMarginStart(steps.getChildCount() == 0 ? 0 : dp(6));
            steps.addView(button, params);
            return button;
        }

        private TextView arrow(LinearLayout actions, String symbol, int description, int direction) {
            TextView button = addSegment(actions, 0, actions.getChildCount() == 0 ? 0 : 6);
            button.setText(symbol);
            button.setTextSize(20);
            button.setContentDescription(text(description));
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) button.getLayoutParams();
            params.width = dp(52);
            params.weight = 0;
            button.setOnClickListener(v -> {
                int target = index + direction;
                select(profile.track.swap(index, target), target, true);
            });
            return button;
        }

        private void preset(LinearLayout row, int label, HgramHapticTrack.Preset preset) {
            TextView button = addSegment(row, label, row.getChildCount() == 0 ? 0 : 6);
            button.setOnClickListener(v -> {
                select(preset.track, 0, true);
                preview();
            });
        }

        private void syncRecording() {
            markSelected(record, recording);
            record.setText(text(recording ? R.string.HgramTrackStop : R.string.HgramTrackRecord));
            instructions.setVisibility(recording ? View.VISIBLE : View.GONE);
        }

        private void record(HgramHapticEffect effect) {
            long now = SystemClock.uptimeMillis();
            int gap = previousEnd == 0 ? 0 : (int) Math.min(HgramHapticTrack.MAX_PAUSE_MS,
                    Math.max(0, now - previousEnd));
            Step step = new Step(effect, draft.strengthPercent(), draft.durationMs, gap);
            HgramHapticTrack next = previousEnd == 0
                    ? new HgramHapticTrack(step) : profile.track.append(step);
            previousEnd = now + step.durationMs;
            recording = next.size() < HgramHapticTrack.MAX_STEPS;
            display(next, next.size() - 1, true);
            HgramHaptics.preview(context, place, draft);
        }

        private void select(HgramHapticTrack track, int position, boolean animate) {
            recording = false;
            display(track, position, animate);
        }

        private void display(HgramHapticTrack track, int position, boolean animate) {
            profile.track = track;
            index = position;
            boolean active = track != null;
            draft = active ? track.step(position).pulse() : profile;
            markSelected(pulseMode, !active);
            markSelected(trackMode, active);
            panel.setVisibility(active ? View.VISIBLE : View.GONE);
            pauseSlider.setVisibility(active ? View.VISIBLE : View.GONE);
            rhythmPanel.setVisibility(active ? View.GONE : View.VISIBLE);
            if (active) {
                syncRecording();
                pause = track.step(position).pauseMs;
                pauseSlider.setValue(pause);
                for (int i = 0; i < buttons.length; i++) {
                    buttons[i].setVisibility(i < track.size() ? View.VISIBLE : View.GONE);
                    if (i < track.size()) bindStep(i);
                }
                append.setVisibility(track.size() < buttons.length ? View.VISIBLE : View.GONE);
                enabled(earlier, index > 0);
                enabled(later, index < track.size() - 1);
                enabled(remove, track.size() > 1);
                strip.post(() -> {
                    TextView selected = buttons[index];
                    strip.smoothScrollTo(selected.getLeft() - (strip.getWidth() - selected.getWidth()) / 2, 0);
                });
            }
            refreshControls(animate);
        }

        private void enabled(View view, boolean enabled) {
            view.setEnabled(enabled);
            view.setAlpha(enabled ? 1f : .45f);
        }

        private void bindStep(int i) {
            Step step = profile.track.step(i);
            String name = text(step.effect.localizedNameRes());
            buttons[i].setText(text(R.string.HgramTrackStep, i + 1, name, step.durationMs));
            buttons[i].setContentDescription(text(R.string.HgramTrackDescription, i + 1, name,
                    step.strength, step.durationMs, step.pauseMs));
            markSelected(buttons[i], i == index);
        }

        private void updateStep() {
            Step step = profile.track.step(index);
            if (step.effect == draft.effect && step.strength == draft.strengthPercent()
                    && step.durationMs == draft.durationMs && step.pauseMs == pause) return;
            profile.track = profile.track.replace(index,
                    new Step(draft.effect, draft.strengthPercent(), draft.durationMs, pause));
            bindStep(index);
        }
    }

    private void addCharacterPicker() {
        add(body, heading(R.string.HgramTactileCharacter), 14);
        HorizontalScrollView strip = new HorizontalScrollView(context);
        effectStrip = strip;
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        strip.setPadding(dp(16), 0, dp(16), 0);
        strip.setOnTouchListener((view, event) -> {
            holdParentIntercept(view, event);
            return false;
        });
        LinearLayout cards = row();
        strip.addView(cards, new HorizontalScrollView.LayoutParams(WRAP_CONTENT, WRAP_CONTENT));
        LinearLayout.LayoutParams stripParams = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        stripParams.topMargin = dp(8);
        // The strip is full-bleed inside the padded body, so cards scroll under the edge.
        stripParams.setMarginStart(-dp(16));
        stripParams.setMarginEnd(-dp(16));
        body.addView(strip, stripParams);
        for (int i = 0; i < EFFECTS.length; i++) {
            HgramHapticEffect effect = EFFECTS[i];
            LinearLayout card = column();
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(7), dp(8), dp(7), dp(8));
            card.setMinimumWidth(dp(72));
            card.setMinimumHeight(dp(72));
            card.setFocusable(true);
            card.setContentDescription(text(effect.localizedNameRes()));
            animatePress(card);
            typeCards[i] = card;

            Glyph icon = new Glyph(i);
            icon.setColor(mutedColor);
            card.addView(icon, new LinearLayout.LayoutParams(dp(44), dp(24)));
            typeGlyphs[i] = icon;

            TextView name = label(effect.localizedNameRes(), 12, textColor);
            name.setGravity(Gravity.CENTER);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setMaxWidth(dp(82));
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
            nameParams.topMargin = dp(4);
            card.addView(name, nameParams);
            typeNames[i] = name;

            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    WRAP_CONTENT, WRAP_CONTENT);
            params.setMarginStart(i == 0 ? 0 : dp(6));
            cards.addView(card, params);
            card.setOnClickListener(v -> {
                if (trackControls.recording) {
                    trackControls.record(effect);
                    return;
                }
                draft.effect = effect;
                updateTypeSelection();
                updateWave(true);
                preview();
            });
        }
    }

    private void addTuning() {
        add(body, heading(R.string.HgramTactileTuning), 16);
        LinearLayout mode = row();
        add(body, mode, 8);
        padButton = addSegment(mode, R.string.HgramTactilePad, 0);
        preciseButton = addSegment(mode, R.string.HgramTactilePrecise, 6);
        padButton.setOnClickListener(v -> setPrecise(false));
        preciseButton.setOnClickListener(v -> setPrecise(true));

        LinearLayout tuningControls = column();
        add(body, tuningControls, 8);
        padLayout = column();
        padLayout.setPadding(dp(12), dp(8), dp(12), dp(8));
        padLayout.setBackground(round(16, surface));
        tuningControls.addView(padLayout);
        addPadWithAxes();

        preciseLayout = column();
        tuningControls.addView(preciseLayout);
        strengthSlider = new Slider(R.string.HgramHapticStrength, MIN_STRENGTH, MAX_STRENGTH,
                true, draftValue -> draft.setStrengthPercent(draftValue));
        durationSlider = new Slider(R.string.HgramTactileDepth, MIN_DURATION, MAX_DURATION,
                false, draftValue -> draft.durationMs = draftValue);
        add(preciseLayout, strengthSlider, 0);
        add(preciseLayout, durationSlider, 5);
        updateMode();
    }

    /** Strength grows upwards, duration grows to the right: each label sits on its own axis end. */
    private void addPadWithAxes() {
        TextView top = axisLabel(R.string.HgramTactileStrong);
        padLayout.addView(top, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));

        LinearLayout middle = row();
        middle.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        padLayout.addView(middle, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        middle.addView(axisLabel(R.string.HgramTactileSharp), new LinearLayout.LayoutParams(WRAP_CONTENT, dp(148)));
        pad = new TuningPad();
        middle.addView(pad, new LinearLayout.LayoutParams(0, dp(148), 1f));
        middle.addView(axisLabel(R.string.HgramTactileSoftTail), new LinearLayout.LayoutParams(WRAP_CONTENT, dp(148)));

        TextView bottom = axisLabel(R.string.HgramTactileSoft);
        padLayout.addView(bottom, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    }

    private TextView axisLabel(int text) {
        TextView view = label(text, 11, mutedColor);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(4), dp(2), dp(4), dp(2));
        return view;
    }

    private void setPrecise(boolean enabled) {
        if (exact == enabled) {
            return;
        }
        beginReflow();
        exact = enabled;
        syncTuning();
        updateMode();
    }

    private void updateMode() {
        markSelected(padButton, !exact);
        markSelected(preciseButton, exact);
        padLayout.setVisibility(exact ? View.GONE : View.VISIBLE);
        preciseLayout.setVisibility(exact ? View.VISIBLE : View.GONE);
    }

    private void addRhythm() {
        rhythmPanel = column();
        add(body, rhythmPanel, 16);
        add(rhythmPanel, heading(R.string.HgramTactileRhythm), 0);
        LinearLayout rhythm = row();
        add(rhythmPanel, rhythm, 8);
        for (int i = 0; i < rhythmButtons.length; i++) {
            int pattern = i;
            TextView segment = addSegment(rhythm, RHYTHM_NAMES[i], i == 0 ? 0 : 4);
            segment.setTextSize(11);
            segment.setLineSpacing(0, .95f);
            segment.setMaxLines(2);
            segment.setText(RHYTHM_MARKS[i] + "\n" + text(RHYTHM_NAMES[i]));
            rhythmButtons[i] = segment;
            segment.setOnClickListener(v -> {
                if (draft.pattern != pattern) {
                    stopRecording(false);
                    beginReflow();
                    draft.pattern = pattern;
                    updateRhythmControls();
                    updateWave(true);
                }
                preview();
            });
        }
        LinearLayout rhythmControls = column();
        add(rhythmPanel, rhythmControls, 6);
        gapSlider = new Slider(R.string.HgramTactileInterval, 25, 160, false,
                draftValue -> draft.gapMs = draftValue);
        add(rhythmControls, gapSlider, 0);

        sequencer = column();
        add(rhythmControls, sequencer, 0);
        LinearLayout sequence = row();
        sequence.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        add(sequencer, sequence, 4);
        for (int i = 0; i < STEP_COUNT; i++) {
            int step = i;
            StepPad button = new StepPad(i);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1f);
            params.setMarginStart(i == 0 ? 0 : dp(5));
            sequence.addView(button, params);
            stepButtons[i] = button;
            button.setOnClickListener(v -> {
                stopRecording(false);
                int next = draft.customSteps ^ (1 << step);
                if (next != 0) {
                    draft.customSteps = next;
                    // A manual step edit puts the sequence back on the regular grid.
                    draft.customOffsetsMs = null;
                    updateSteps();
                    updateWave(true);
                    preview();
                }
            });
        }
        tapButton = button(R.string.HgramTactileTapToBeat, 13);
        tapButton.setTextColor(accent);
        tapButton.setMinimumHeight(dp(44));
        tapButton.setBackground(selector(14, surface, ColorUtils.setAlphaComponent(accent, 44)));
        LinearLayout.LayoutParams tapParams = new LinearLayout.LayoutParams(MATCH_PARENT, dp(44));
        tapParams.topMargin = dp(8);
        sequencer.addView(tapButton, tapParams);
        tapButton.setOnClickListener(v -> recordTap());
    }

    private void addFooter() {
        footer = row();
        footer.setPadding(dp(16), dp(8), dp(16), dp(12));
        footer.setBackgroundColor(background);
        View border = new View(context);
        border.setBackgroundColor(surface);
        root.addView(border, new LinearLayout.LayoutParams(MATCH_PARENT, dp(1)));
        root.addView(footer, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        TextView test = addSegment(footer, R.string.HgramHapticPreview, 0);
        test.setTextColor(accent);
        test.setOnClickListener(v -> preview());
        TextView save = addSegment(footer, R.string.HgramHapticSave, 8);
        int onAccent = ColorUtils.calculateLuminance(accent) > .179 ? Color.BLACK : Color.WHITE;
        save.setTextColor(onAccent);
        save.setBackground(selector(14, accent, ColorUtils.setAlphaComponent(onAccent, 42)));
        save.setOnClickListener(v -> save());
    }

    /** The card already ends above the gesture bar, so only an orphaned inset needs extra gap. */
    private void applyFooterInsets() {
        if (footer == null) {
            return;
        }
        final int extra = Math.max(0, footerInsetBottom - sheet.getBottomInset());
        final int bottom = dp(12) + extra;
        if (footer.getPaddingBottom() != bottom) {
            footer.setPadding(dp(16), dp(8), dp(16), bottom);
        }
    }

    private void refreshControls(boolean animate) {
        syncTuning();
        gapSlider.setValue(draft.gapMs);
        updateTypeSelection();
        if (!trackControls.recording) {
            effectStrip.post(() -> {
                View card = typeCards[effect(draft).ordinal()];
                int left = effectStrip.getScrollX();
                int width = effectStrip.getWidth() - effectStrip.getPaddingLeft() - effectStrip.getPaddingRight();
                if (card.getLeft() < left || card.getRight() > left + width) {
                    effectStrip.smoothScrollTo(card.getLeft() - (width - card.getWidth()) / 2, 0);
                }
            });
        }
        updateRhythmControls();
        updateWave(animate);
        hero.removeCallbacks(refreshBackend);
        updateBackend();
    }

    private void syncTuning() {
        pad.invalidate();
        strengthSlider.setValue(draft.strengthPercent());
        durationSlider.setValue(draft.durationMs);
    }

    private void updateTypeSelection() {
        for (int i = 0; i < EFFECTS.length; i++) {
            boolean selected = effect(draft) == EFFECTS[i];
            markSelected(typeCards[i], selected);
            typeNames[i].setTextColor(selected ? accent : textColor);
            typeGlyphs[i].setColor(selected ? accent : mutedColor);
        }
    }

    private void updateRhythmControls() {
        for (int i = 0; i < rhythmButtons.length; i++) {
            markSelected(rhythmButtons[i], draft.pattern == i);
        }
        gapSlider.setVisibility(draft.pattern == 1 || draft.pattern == 2 ? View.VISIBLE : View.GONE);
        sequencer.setVisibility(draft.pattern == CUSTOM ? View.VISIBLE : View.GONE);
        updateSteps();
    }

    private void updateSteps() {
        int packedIndex = 0;
        for (int i = 0; i < STEP_COUNT; i++) {
            boolean active = (draft.customSteps & (1 << i)) != 0;
            StepPad step = stepButtons[i];
            markSelected(step, active);
            int[] offsets = draft.customOffsetsMs;
            int offsetIndex = offsets != null && offsets.length == STEP_COUNT ? i : packedIndex;
            if (active && offsets != null && offsetIndex < offsets.length) {
                step.setContentDescription(resolveFormat(R.string.HgramTactileTimedStep,
                        i + 1, offsets[offsetIndex]));
            } else {
                step.setContentDescription(resolveFormat(R.string.HgramTactileStep, i + 1));
            }
            if (active) {
                packedIndex++;
            }
        }
        tapButton.setText(recordedCount == 0
                ? resolve(draft.customOffsetsMs == null ? R.string.HgramTactileTapToBeat
                        : R.string.HgramTactileRetap)
                : resolveFormat(R.string.HgramTactileTapCount, recordedCount, STEP_COUNT));
    }

    private void recordTap() {
        long now = SystemClock.uptimeMillis();
        if (recordedCount == 0 || now - recordStart > HgramHapticProfile.MAX_CUSTOM_OFFSET_MS) {
            recordedCount = 0;
            recordStart = now;
        }
        recorded[recordedCount++] = (int) (now - recordStart);
        draft.customSteps = (1 << recordedCount) - 1;
        draft.customOffsetsMs = Arrays.copyOf(recorded, recordedCount);
        updateSteps();
        updateWave(true);
        playMicroTick(22, 0);
        tapButton.removeCallbacks(finishRecording);
        if (recordedCount == STEP_COUNT) {
            stopRecording(true);
        } else {
            tapButton.postDelayed(finishRecording, RECORD_IDLE_MS);
        }
    }

    private void stopRecording(boolean play) {
        tapButton.removeCallbacks(finishRecording);
        if (recordedCount == 0) {
            return;
        }
        recordedCount = 0;
        updateSteps();
        if (play) {
            preview();
        }
    }

    /**
     * Pads and sliders can emit several events per frame: the summary text follows
     * immediately while the sampled curve is coalesced to one update per frame.
     */
    private void updateWave(boolean animate) {
        waveMorph |= animate;
        if (profile.track != null) {
            trackControls.updateStep();
            heroSummary.setText(summary(place, profile));
        } else {
            heroSummary.setText(resolveFormat(R.string.HgramTactileScopeSummary, effectName(draft),
                    draft.strengthPercent(), draft.durationMs));
        }
        hero.setContentDescription(resolveFormat(R.string.HgramTactileScopeDescription,
                heroSummary.getText(), resolve(R.string.HgramHapticPreview)));
        if (!wavePending) {
            wavePending = true;
            final long since = lastSampleAt == 0 ? Long.MAX_VALUE
                    : SystemClock.uptimeMillis() - lastSampleAt;
            if (since >= SAMPLE_INTERVAL_MS) {
                wave.post(commitWaveRunnable);
            } else {
                wave.postDelayed(commitWaveRunnable, SAMPLE_INTERVAL_MS - since);
            }
        }
    }

    private void commitWave() {
        wavePending = false;
        final boolean animate = waveMorph;
        waveMorph = false;
        lastSampleAt = SystemClock.uptimeMillis();
        wave.setProfile(place, profile, animate);
        hero.removeCallbacks(refreshBackend);
        // The engine badge only needs a coarse refresh while a finger is dragging.
        hero.postDelayed(refreshBackend, 160);
    }

    private void updateBackend() {
        int backendName;
        switch (HgramHaptics.previewBackend(context, place, profile)) {
            case ENVELOPE:
                backendName = R.string.HgramTactileBackendEnvelope;
                break;
            case PRIMITIVE:
                backendName = R.string.HgramTactileBackendPrimitive;
                break;
            case SHAPED:
                backendName = R.string.HgramTactileBackendShaped;
                break;
            case ON_OFF:
                backendName = R.string.HgramTactileBackendOnOff;
                break;
            default:
                backendName = R.string.HgramTactileBackendUnavailable;
                break;
        }
        backendLabel.setText(resolve(backendName));
    }

    private void preview() {
        if (saved || sheet.isDismissed()) {
            return;
        }
        if (wavePending) {
            wave.removeCallbacks(commitWaveRunnable);
            commitWave();
        }
        final int duration = HgramHaptics.previewDurationMs(context, place, profile);
        HgramHaptics.preview(context, place, profile);
        wave.play(duration > 0 ? duration : draft.durationMs);
        if (recoil != null) {
            recoil.cancel();
            recoil = null;
        }
        resetHero();
        if (!HgramTactileWaveView.smoothFramesEnabled()) {
            return;
        }
        final float force = draft.strengthPercent() / 100f;
        recoil = ValueAnimator.ofFloat(0f, 1f);
        recoil.setDuration(HgramTactileWaveView.scaledDuration(300));
        recoil.addUpdateListener(animation -> {
            float t = animation.getAnimatedFraction();
            float decay = 1f - t;
            float impulse = (float) Math.sin(t * Math.PI * 3f) * decay * decay * force;
            hero.setTranslationY(dp(4) * impulse);
            hero.setScaleX(1f - .025f * impulse);
            hero.setScaleY(1f - .025f * impulse);
            backendLabel.setAlpha(1f - .3f * (float) Math.sin(t * Math.PI));
        });
        recoil.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                resetHero();
            }
        });
        recoil.start();
    }

    private void resetHero() {
        hero.setTranslationY(0f);
        hero.setScaleX(1f);
        hero.setScaleY(1f);
        backendLabel.setAlpha(1f);
    }

    private void playMicroTick(int strength, int pattern) {
        HgramHapticProfile tick = new HgramHapticProfile(50, 10, pattern, 40, HgramHapticEffect.TICK);
        tick.setStrengthPercent(strength);
        HgramHaptics.preview(context, place, tick);
    }

    private void save() {
        if (saved || sheet.isDismissed()) {
            return;
        }
        saved = true;
        profile.save(place);
        playMicroTick(27, 1);
        sheet.dismiss();
        if (onSaved != null) {
            onSaved.run();
        }
    }

    private void beginReflow() {
        if (HgramTactileWaveView.animationsEnabled() && body.isLaidOut()) {
            AutoTransition transition = new AutoTransition();
            transition.setDuration(HgramTactileWaveView.scaledDuration(170));
            transition.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            TransitionManager.beginDelayedTransition(body, transition);
        }
    }

    private static HgramHapticEffect effect(HgramHapticProfile profile) {
        return profile.effect == null ? HgramHapticEffect.AUTO : profile.effect;
    }

    private static String effectName(HgramHapticProfile profile) {
        return resolve(effect(profile).localizedNameRes());
    }

    private static int rhythmIndex(HgramHapticProfile profile) {
        return Math.max(0, Math.min(profile.pattern, CUSTOM));
    }

    /**
     * The tactile keys live outside the generated localization packs, so
     * {@link LocaleController} can answer "LOC_ERR:null"; the packaged resources are
     * the correct, already localized fallback.
     */
    static String resolve(int res) {
        if (res == 0) {
            return "";
        }
        String value = LocaleController.getString(res);
        if (value == null || value.startsWith("LOC_ERR")) {
            value = packaged(res);
        }
        return value == null ? "" : value;
    }

    static String resolveFormat(int res, Object... args) {
        if (res == 0) {
            return "";
        }
        String value = LocaleController.formatString(res, args);
        if (value == null || value.startsWith("LOC_ERR")) {
            try {
                value = String.format(packaged(res), args);
            } catch (Exception ignore) {
                value = packaged(res);
            }
        }
        return value == null ? "" : value;
    }

    private static String packaged(int res) {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return null;
        }
        try {
            return context.getResources().getString(res);
        } catch (Exception ignore) {
            return null;
        }
    }

    private String text(int res) {
        return resolve(res);
    }

    private String text(int res, Object... args) {
        return resolveFormat(res, args);
    }

    private void markSelected(View view, boolean selected) {
        if (view.getBackground() != null && view.isSelected() == selected) {
            return;
        }
        view.setSelected(selected);
        view.setBackground(selector(14, selected ? ColorUtils.blendARGB(background, accent, .15f)
                : surface, ColorUtils.setAlphaComponent(accent, 44)));
        if (view instanceof TextView) {
            ((TextView) view).setTextColor(selected ? accent : textColor);
        }
    }

    private TextView addSegment(LinearLayout row, int text, int space) {
        TextView view = button(text, 13);
        view.setMinimumHeight(dp(48));
        view.setPadding(dp(4), dp(5), dp(4), dp(5));
        view.setBackground(selector(14, surface, ColorUtils.setAlphaComponent(accent, 44)));
        row.addView(view, weighted(WRAP_CONTENT, space));
        return view;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private static void add(LinearLayout layout, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.topMargin = dp(topMargin);
        layout.addView(view, params);
    }

    private static LinearLayout.LayoutParams weighted(int height, int marginStart) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, height, 1f);
        params.setMarginStart(dp(marginStart));
        return params;
    }

    private TextView heading(int text) {
        TextView view = label(text, 15, textColor);
        view.setTypeface(AndroidUtilities.bold());
        ViewCompat.setAccessibilityHeading(view, true);
        return view;
    }

    private TextView label(int text, int size, int color) {
        TextView view = new TextView(context);
        if (text != 0) {
            view.setText(resolve(text));
        }
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView button(int text, int size) {
        TextView view = new TextView(context) {
            @Override
            public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(info);
                info.setClassName("android.widget.Button");
            }
        };
        if (text != 0) {
            view.setText(resolve(text));
        }
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(textColor);
        view.setTypeface(AndroidUtilities.bold());
        view.setFocusable(true);
        view.setBackground(selector(14, Color.TRANSPARENT, ColorUtils.setAlphaComponent(accent, 44)));
        animatePress(view);
        return view;
    }

    private static GradientDrawable round(int radius, int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }

    private static Drawable selector(int radius, int normal, int pressed) {
        return Theme.createSimpleSelectorRoundRectDrawable(dp(radius), normal, pressed, Color.WHITE);
    }

    private static void animatePress(View view) {
        if (!HgramTactileWaveView.animationsEnabled()) {
            return;
        }
        StateListAnimator states = new StateListAnimator();
        AnimatorSet press = scale(view, .95f);
        press.setDuration(HgramTactileWaveView.scaledDuration(80));
        states.addState(new int[]{android.R.attr.state_pressed, android.R.attr.state_enabled}, press);
        AnimatorSet release = scale(view, 1f);
        release.setDuration(HgramTactileWaveView.scaledDuration(240));
        release.setInterpolator(new OvershootInterpolator(1.25f));
        states.addState(new int[0], release);
        view.setStateListAnimator(states);
    }

    private static AnimatorSet scale(View view, float end) {
        AnimatorSet scale = new AnimatorSet();
        scale.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, end),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, end));
        return scale;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void holdParentIntercept(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                view.getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                view.getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
    }

    /** Compact beat cell: a dot for the state plus the step number, no long labels. */
    private final class StepPad extends View {
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String number;

        StepPad(int index) {
            super(context);
            number = String.valueOf(index + 1);
            numberPaint.setTextSize(dp(12));
            numberPaint.setTypeface(AndroidUtilities.bold());
            numberPaint.setTextAlign(Paint.Align.CENTER);
            setFocusable(true);
            setClickable(true);
            setBackground(selector(12, surface, ColorUtils.setAlphaComponent(accent, 44)));
            animatePress(this);
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.Button");
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (getWidth() == 0 || getHeight() == 0) {
                return;
            }
            final boolean active = isSelected();
            final float centerX = getWidth() / 2f;
            dotPaint.setColor(active ? accent : mutedColor);
            canvas.drawCircle(centerX, dp(13), dp(2.75f), dotPaint);
            numberPaint.setColor(active ? accent : textColor);
            canvas.drawText(number, centerX, getHeight() - dp(9), numberPaint);
        }
    }

    /** Distinct vector shapes: a needle, a double bounce, a wide arc, a decaying tail… */
    private final class Glyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int kind;
        private int color;

        Glyph(int kind) {
            super(context);
            this.kind = kind;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setColor(int value) {
            if (color == value) {
                return;
            }
            color = value;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float left = dp(2);
            final float right = getWidth() - dp(2);
            final float top = dp(3);
            final float bottom = getHeight() - dp(3);
            if (right <= left || bottom <= top) {
                return;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
            path.rewind();
            final int steps = 36;
            float previousX = left;
            float previousY = bottom - envelope(0f) * (bottom - top);
            path.moveTo(previousX, previousY);
            for (int i = 1; i <= steps; i++) {
                float u = i / (float) steps;
                float x = left + (right - left) * u;
                float y = bottom - envelope(u) * (bottom - top);
                path.quadTo(previousX, previousY, (previousX + x) * .5f, (previousY + y) * .5f);
                previousX = x;
                previousY = y;
            }
            path.lineTo(previousX, previousY);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawPath(path, paint);
        }

        private float envelope(float u) {
            switch (kind) {
                case 1: // TICK: a single sharp needle
                    return bump(u, .5f, .075f);
                case 2: // CLICK: a double bounce with a dip in between
                    return Math.max(bump(u, .3f, .085f), .68f * bump(u, .63f, .095f));
                case 3: // THUD: one wide, low arc
                    return u > .1f && u < .9f
                            ? (float) Math.pow(Math.sin((u - .1f) / .8f * Math.PI), .8f) : 0f;
                case 4: { // POP: instant attack, fast decay, small echo
                    float attack = u < .24f ? 0f : (u < .3f ? (u - .24f) / .06f : 1f);
                    float decay = u < .3f ? 0f : (float) Math.exp(-(u - .3f) * 7.5);
                    return Math.min(1f, attack * decay + .24f * bump(u, .68f, .1f));
                }
                case 5: { // RISE: smooth climb, quick release
                    if (u < .14f) {
                        return 0f;
                    }
                    if (u < .7f) {
                        float t = (u - .14f) / .56f;
                        return t * t * (3f - 2f * t);
                    }
                    return Math.max(0f, 1f - (u - .7f) / .2f);
                }
                case 6: { // FALL: hard attack, long decay
                    if (u < .2f) {
                        return u / .2f;
                    }
                    return (float) Math.exp(-(u - .2f) * 5.2);
                }
                case 7: // SPIN: a train of waves
                    return .18f + .82f * Math.abs((float) Math.sin(u * Math.PI * 3f));
                case 0: // AUTO: mixed adaptive envelope
                default:
                    return Math.min(1f, .85f * bump(u, .18f, .075f)
                            + .5f * bump(u, .44f, .095f) + .3f * bump(u, .7f, .12f));
            }
        }

        private float bump(float u, float center, float width) {
            float d = (u - center) / width;
            return (float) Math.exp(-d * d);
        }
    }

    /**
     * The sheet's custom view is bottom aligned: if its wrap-content height ever exceeds the
     * window, everything above the card bottom (the header's second line, the hero card) is
     * clipped away. Measure the fixed rows first and give the scroll exactly the leftover
     * budget, so the card can never be taller than the window even when the spec is loose.
     */
    private final class SheetLayout extends LinearLayout {
        SheetLayout(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int windowLimit = AndroidUtilities.displaySize.y * 9 / 10;
            final int available = Math.min(windowLimit, MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
                    ? Math.max(dp(240), AndroidUtilities.displaySize.y - dp(48))
                    : MeasureSpec.getSize(heightMeasureSpec));
            final int parentHeight = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
            int used = getPaddingTop() + getPaddingBottom();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child == scroll || child.getVisibility() == View.GONE) {
                    continue;
                }
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) child.getLayoutParams();
                measureChildWithMargins(child, widthMeasureSpec, 0, parentHeight, used);
                used += child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
            }
            int scrollHeight = 0;
            if (scroll != null) {
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) scroll.getLayoutParams();
                final int budget = Math.max(0, available - used
                        - params.topMargin - params.bottomMargin);
                final int scrollWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight()
                        - params.leftMargin - params.rightMargin);
                scroll.measure(MeasureSpec.makeMeasureSpec(scrollWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(budget, MeasureSpec.AT_MOST));
                scrollHeight = scroll.getMeasuredHeight() + params.topMargin + params.bottomMargin;
            }
            setMeasuredDimension(width, Math.min(available, used + scrollHeight));
        }
    }

    /** Keeps a scrolled menu scrolling to the top before the sheet starts its drag. */
    private final class StudioScrollView extends ScrollView {
        StudioScrollView(Context context) {
            super(context);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(getScrollY() > 0);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return super.dispatchTouchEvent(event);
        }
    }

    private final class Slider extends LinearLayout {
        private final SeekBar bar;
        private final TextView value;
        private final int minimum;
        private final boolean percent;

        Slider(int title, int minimum, int maximum, boolean percent, IntConsumer change) {
            super(context);
            this.minimum = minimum;
            this.percent = percent;
            setOrientation(VERTICAL);
            setPadding(dp(10), dp(6), dp(10), 0);
            setBackground(round(14, surface));
            LinearLayout labels = row();
            addView(labels, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            labels.addView(label(title, 14, textColor), weighted(WRAP_CONTENT, 0));
            value = label(0, 13, mutedColor);
            labels.addView(value);
            bar = new SeekBar(context) {
                @Override
                public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(info);
                    info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                            minimum, maximum, getProgress() + minimum));
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        info.setStateDescription(value.getText());
                    }
                }
            };
            bar.setContentDescription(resolve(title));
            bar.setMax(maximum - minimum);
            bar.setProgressTintList(ColorStateList.valueOf(accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(accent, 61)));
            bar.setThumbTintList(ColorStateList.valueOf(accent));
            addView(bar, new LayoutParams(MATCH_PARENT, dp(48)));
            bar.setOnTouchListener((view, event) -> {
                holdParentIntercept(view, event);
                return false;
            });
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                private boolean tracking;

                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) {
                        return;
                    }
                    int next = progress + minimum;
                    change.accept(next);
                    showValue(next);
                    pad.invalidate();
                    updateWave(true);
                    if (!tracking) {
                        preview();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    tracking = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    tracking = false;
                    preview();
                }
            });
        }

        void setValue(int raw) {
            bar.setProgress(clamp(raw - minimum, 0, bar.getMax()));
            showValue(raw);
        }

        private void showValue(int raw) {
            value.setText(text(percent ? R.string.HgramTactilePercent : R.string.HgramTactileMs, raw));
        }
    }

    private final class TuningPad extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF badgeRect = new RectF();
        private final Path dashPath = new Path();
        private final float padding = dp(18);
        private final DashPathEffect crosshair = new DashPathEffect(new float[]{dp(3), dp(4)}, 0);
        private final ValueAnimator haloAnimator = ValueAnimator.ofFloat(0f, 1f);
        private float halo;
        private float downX;
        private float downY;
        private int initialStrength;
        private int initialDuration;
        private int lastZone;
        private boolean dragging;
        private boolean adjustX;
        private boolean adjustY;

        TuningPad() {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            badgeText.setTextSize(dp(11));
            badgeText.setTypeface(AndroidUtilities.bold());
            haloAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            haloAnimator.addUpdateListener(animation -> {
                halo = (float) animation.getAnimatedValue();
                invalidate();
            });
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            final float left = padding;
            final float top = padding;
            final float right = getWidth() - padding;
            final float bottom = getHeight() - padding;
            if (right <= left || bottom <= top) {
                return;
            }
            // Track outline well inside the view so the puck never overlaps the edge.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(ColorUtils.setAlphaComponent(accent, 51));
            paint.setPathEffect(null);
            canvas.drawRoundRect(left - dp(5), top - dp(5), right + dp(5), bottom + dp(5),
                    dp(12), dp(12), paint);

            paint.setColor(ColorUtils.setAlphaComponent(accent, 34));
            for (int i = 0; i <= 4; i++) {
                float x = left + (right - left) * i / 4f;
                float y = top + (bottom - top) * i / 4f;
                canvas.drawLine(x, top, x, bottom, paint);
                canvas.drawLine(left, y, right, y, paint);
            }

            final float x = puckX();
            final float y = puckY();
            // Soft glow: stacked translucent rings instead of a per-frame shader.
            paint.setStyle(Paint.Style.FILL);
            final float glow = .5f + .5f * halo;
            paint.setColor(ColorUtils.setAlphaComponent(accent, (int) (16 * glow)));
            canvas.drawCircle(x, y, dp(17), paint);
            paint.setColor(ColorUtils.setAlphaComponent(accent, (int) (26 * glow)));
            canvas.drawCircle(x, y, dp(13), paint);

            // Thin crosshair to the track edges.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setPathEffect(crosshair);
            paint.setColor(ColorUtils.setAlphaComponent(accent, 118));
            dashPath.rewind();
            dashPath.moveTo(x, top);
            dashPath.lineTo(x, bottom);
            dashPath.moveTo(left, y);
            dashPath.lineTo(right, y);
            canvas.drawPath(dashPath, paint);
            paint.setPathEffect(null);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ColorUtils.setAlphaComponent(Color.WHITE, 235));
            canvas.drawCircle(x, y, dp(10), paint);
            paint.setColor(accent);
            canvas.drawCircle(x, y, dp(6.5f), paint);
            paint.setColor(ColorUtils.setAlphaComponent(Color.WHITE, 150));
            canvas.drawCircle(x - dp(2), y - dp(2.5f), dp(2), paint);

            drawBadge(canvas, x, y, left, top, right, bottom);
        }

        private void drawBadge(Canvas canvas, float x, float y,
                               float left, float top, float right, float bottom) {
            final String label = text(R.string.HgramTactilePercent, draft.strengthPercent())
                    + " · " + text(R.string.HgramTactileMs, draft.durationMs);
            final float textWidth = badgeText.measureText(label);
            final float textHeight = badgeText.descent() - badgeText.ascent();
            final float width = textWidth + dp(16);
            final float height = textHeight + dp(8);
            float badgeX = x + dp(14);
            if (badgeX + width > right) {
                badgeX = x - dp(14) - width;
            }
            badgeX = Math.max(left - dp(5), Math.min(right + dp(5) - width, badgeX));
            float badgeY = y - dp(14) - height;
            if (badgeY < top - dp(5)) {
                badgeY = Math.min(bottom + dp(5) - height, y + dp(14));
            }
            badgeRect.set(badgeX, badgeY, badgeX + width, badgeY + height);
            badgePaint.setStyle(Paint.Style.FILL);
            badgePaint.setColor(ColorUtils.setAlphaComponent(background, 242));
            canvas.drawRoundRect(badgeRect, dp(9), dp(9), badgePaint);
            badgePaint.setStyle(Paint.Style.STROKE);
            badgePaint.setStrokeWidth(dp(1));
            badgePaint.setColor(ColorUtils.setAlphaComponent(accent, 71));
            canvas.drawRoundRect(badgeRect, dp(9), dp(9), badgePaint);
            badgeText.setColor(textColor);
            canvas.drawText(label, badgeX + dp(8), badgeY + dp(4) - badgeText.ascent(), badgeText);
        }

        private float puckX() {
            float duration = clamp(draft.durationMs, MIN_DURATION, MAX_DURATION) - MIN_DURATION;
            return padding + (getWidth() - 2f * padding) * duration / (MAX_DURATION - MIN_DURATION);
        }

        private float puckY() {
            float strength = MAX_STRENGTH - clamp(draft.strengthPercent(), MIN_STRENGTH, MAX_STRENGTH);
            return padding + (getHeight() - 2f * padding) * strength / (MAX_STRENGTH - MIN_STRENGTH);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    downX = event.getX();
                    downY = event.getY();
                    initialStrength = draft.intensity;
                    initialDuration = draft.durationMs;
                    lastZone = zone();
                    adjustX = Math.abs(downX - puckX()) > dp(13);
                    adjustY = Math.abs(downY - puckY()) > dp(13);
                    animateHalo(1f);
                    movePuck(downX, downY);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        movePuck(event.getX(), event.getY());
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        movePuck(event.getX(), event.getY());
                        finishDrag();
                        performClick();
                        preview();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        draft.intensity = initialStrength;
                        draft.durationMs = initialDuration;
                        updateWave(true);
                        finishDrag();
                    }
                    return true;
                default:
                    return dragging;
            }
        }

        private void movePuck(float x, float y) {
            int strength = draft.strengthPercent();
            int duration = draft.durationMs;
            adjustX |= Math.abs(x - downX) > dp(3);
            adjustY |= Math.abs(y - downY) > dp(3);
            if (adjustX) {
                int next = MIN_DURATION + Math.round((MAX_DURATION - MIN_DURATION)
                        * (x - padding) / Math.max(1f, getWidth() - 2f * padding));
                draft.durationMs = clamp(next, MIN_DURATION, MAX_DURATION);
            }
            if (adjustY) {
                int next = MAX_STRENGTH - Math.round((MAX_STRENGTH - MIN_STRENGTH)
                        * (y - padding) / Math.max(1f, getHeight() - 2f * padding));
                next = clamp(next, MIN_STRENGTH, MAX_STRENGTH);
                if (next != strength) {
                    draft.setStrengthPercent(next);
                }
            }
            if (strength != draft.strengthPercent() || duration != draft.durationMs) {
                invalidate();
                updateWave(true);
                int zone = zone();
                if (zone != lastZone) {
                    lastZone = zone;
                    playMicroTick(18, 0);
                }
            }
        }

        private int zone() {
            int x = (clamp(draft.durationMs, MIN_DURATION, MAX_DURATION) - MIN_DURATION) / 33;
            int y = (clamp(draft.strengthPercent(), MIN_STRENGTH, MAX_STRENGTH) - MIN_STRENGTH) / 24;
            return y * 4 + x;
        }

        private void finishDrag() {
            dragging = false;
            getParent().requestDisallowInterceptTouchEvent(false);
            animateHalo(0f);
        }

        private void animateHalo(float target) {
            haloAnimator.cancel();
            if (HgramTactileWaveView.smoothFramesEnabled()) {
                haloAnimator.setFloatValues(halo, target);
                haloAnimator.setDuration(HgramTactileWaveView.scaledDuration(185));
                haloAnimator.start();
            } else {
                halo = target;
                invalidate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            haloAnimator.cancel();
            super.onDetachedFromWindow();
        }
    }

    private static final class StudioSheet extends BottomSheet {
        private final View content;
        private final int background;

        StudioSheet(Context context, Theme.ResourcesProvider provider, View content, int background) {
            super(context, true, provider);
            this.content = content;
            this.background = background;
            setCanDismissWithSwipe(true);
            setApplyTopPadding(false);
            setApplyBottomPadding(false);
            openDuration = 340;
            if (!HgramTactileWaveView.animationsEnabled()) {
                setShowWithoutAnimation(true);
                skipDismissAnimation();
            }
        }

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            ViewGroup frame = getSheetContainer();
            int left = frame.getPaddingLeft();
            int right = frame.getPaddingRight();
            int top = frame.getPaddingTop();
            int bottom = frame.getPaddingBottom();
            GradientDrawable shape = new GradientDrawable();
            float radius = dp(26);
            shape.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            shape.setColor(background);
            frame.setBackground(new InsetDrawable(shape, left, top, right, 0));
            frame.setPadding(left, top, right, bottom);
        }

        @Override
        protected void appendOpenAnimator(boolean opening, ArrayList<Animator> animators) {
            super.appendOpenAnimator(opening, animators);
            if (opening) {
                animators.add(ObjectAnimator.ofFloat(content, View.TRANSLATION_Y, dp(8), 0f));
                animators.add(ObjectAnimator.ofFloat(content, View.SCALE_X, .985f, 1f));
                animators.add(ObjectAnimator.ofFloat(content, View.SCALE_Y, .985f, 1f));
            } else {
                animators.add(ObjectAnimator.ofFloat(content, View.TRANSLATION_Y, dp(5)));
                animators.add(ObjectAnimator.ofFloat(content, View.SCALE_X, .985f));
                animators.add(ObjectAnimator.ofFloat(content, View.SCALE_Y, .985f));
            }
        }
    }
}
