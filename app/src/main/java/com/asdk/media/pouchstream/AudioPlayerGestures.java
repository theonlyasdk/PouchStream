package com.asdk.media.pouchstream;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;

/**
 * Handles 1:1 drag-to-collapse, YouTube Music-style queue morph, and album-art
 * volume/skip gestures for the integrated audio player overlay.
 */
final class AudioPlayerGestures {

    interface Host {
        void onSkipNext();
        void onSkipPrevious();
        void onExpandChanged(float expandProgress);
        void onQueueChanged(float queueProgress);
    }

    private static final long SETTLE_MS = 260L;
    private static final long OSD_HIDE_MS = 900L;

    private final Context context;
    private final Host host;
    private final View overlay;
    private final View miniPlayer;
    private final View topBar;
    private final View artCard;
    private final View controlsGroup;
    private final View queueSheet;
    private final View queueHandle;
    private final View queueMiniHeader;
    private final View queueTabIndicator;
    private final TextView volumeOsd;
    private final float touchSlop;
    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOsd = this::fadeOutOsd;

    private float expandProgress;
    private float queueProgress;
    private ValueAnimator expandAnim;
    private ValueAnimator queueAnim;

    AudioPlayerGestures(Context context, View root, Host host) {
        this.context = context;
        this.host = host;
        this.overlay = root.findViewById(R.id.audio_player_overlay);
        this.miniPlayer = root.findViewById(R.id.audio_mini_player);
        this.topBar = root.findViewById(R.id.audio_top_bar);
        this.artCard = root.findViewById(R.id.audio_art_card);
        this.controlsGroup = root.findViewById(R.id.audio_controls_group);
        this.queueSheet = root.findViewById(R.id.audio_queue_sheet);
        this.queueHandle = root.findViewById(R.id.audio_queue_handle);
        this.queueMiniHeader = root.findViewById(R.id.audio_queue_mini_header);
        this.queueTabIndicator = root.findViewById(R.id.audio_queue_tab_indicator);
        this.volumeOsd = root.findViewById(R.id.audio_volume_osd);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.density = context.getResources().getDisplayMetrics().density;

        overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            fitArtworkToStage();
            applyExpandProgress(expandProgress);
            applyQueueProgress(queueProgress);
        });

        attachMiniPlayerDrag();
        attachCollapseDrag();
        attachQueueDrag();
        attachArtGestures();
    }

    private void fitArtworkToStage() {
        int overlayW = overlay.getWidth();
        int overlayH = overlay.getHeight();
        int controlsTop = controlsGroup.getTop();
        int topBottom = topBar.getBottom();
        if (overlayW <= 0 || overlayH <= 0 || controlsTop <= 0 || topBottom <= 0) {
            return;
        }
        int padV = Math.round(12f * density);
        int padH = Math.round(48f * density);
        int availH = Math.max(0, (controlsTop - padV) - (topBottom + padV));
        int availW = Math.max(0, overlayW - padH);
        int maxArt = Math.round(360f * density);
        int minArt = Math.round(140f * density);
        int target = Math.max(minArt, Math.min(maxArt, Math.min(availH, availW)));

        ViewGroup.MarginLayoutParams lp =
                (ViewGroup.MarginLayoutParams) artCard.getLayoutParams();
        int desiredTop = topBottom + padV + Math.max(0, (availH - target) / 2);
        if (lp.width != target || lp.height != target || lp.topMargin != desiredTop) {
            lp.width = target;
            lp.height = target;
            lp.topMargin = desiredTop;
            artCard.setLayoutParams(lp);
        }
    }

    float getExpandProgress() {
        return expandProgress;
    }

    float getQueueProgress() {
        return queueProgress;
    }

    void animateExpand(boolean expand) {
        if (expandAnim != null) {
            expandAnim.cancel();
        }
        float target = expand ? 1f : 0f;
        if (expand) {
            overlay.setVisibility(View.VISIBLE);
            overlay.setClickable(true);
            overlay.setFocusable(true);
        }
        expandAnim = ValueAnimator.ofFloat(expandProgress, target);
        expandAnim.setDuration(SETTLE_MS);
        expandAnim.setInterpolator(new DecelerateInterpolator());
        expandAnim.addUpdateListener(a -> applyExpandProgress((float) a.getAnimatedValue()));
        expandAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (expandProgress <= 0.005f) {
                    overlay.setVisibility(View.INVISIBLE);
                    overlay.setClickable(false);
                    overlay.setFocusable(false);
                }
            }
        });
        expandAnim.start();
    }

    void animateQueue(boolean open) {
        if (queueAnim != null) {
            queueAnim.cancel();
        }
        float target = open ? 1f : 0f;
        queueAnim = ValueAnimator.ofFloat(queueProgress, target);
        queueAnim.setDuration(SETTLE_MS);
        queueAnim.setInterpolator(new DecelerateInterpolator());
        queueAnim.addUpdateListener(a -> applyQueueProgress((float) a.getAnimatedValue()));
        queueAnim.start();
    }

    void snapCollapsedImmediate() {
        if (expandAnim != null) {
            expandAnim.cancel();
        }
        if (queueAnim != null) {
            queueAnim.cancel();
        }
        applyQueueProgress(0f);
        applyExpandProgress(0f);
    }

    void applyExpandProgress(float p) {
        expandProgress = Math.max(0f, Math.min(1f, p));
        int h = overlay.getHeight();
        if (h > 0) {
            overlay.setTranslationY((1f - expandProgress) * h);
        }
        boolean active = expandProgress > 0.005f
                || (expandAnim != null && expandAnim.isRunning());
        overlay.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        overlay.setClickable(active);
        overlay.setFocusable(active);
        miniPlayer.setAlpha(1f - Math.min(1f, expandProgress * 2.2f));
        host.onExpandChanged(expandProgress);
    }

    void applyQueueProgress(float p) {
        queueProgress = Math.max(0f, Math.min(1f, p));
        int sheetH = queueSheet.getHeight();
        float handleH = 52f * density;
        float closedY = Math.max(0f, sheetH - handleH);
        queueSheet.setTranslationY((1f - queueProgress) * closedY);

        float controlsAlpha = Math.max(0f, 1f - queueProgress * 1.8f);
        controlsGroup.setAlpha(controlsAlpha);
        controlsGroup.setVisibility(controlsAlpha > 0.02f ? View.VISIBLE : View.INVISIBLE);

        float topAlpha = Math.max(0f, 1f - queueProgress * 2.2f);
        topBar.setAlpha(topAlpha);
        topBar.setVisibility(topAlpha > 0.02f ? View.VISIBLE : View.INVISIBLE);

        float miniAlpha = Math.max(0f, Math.min(1f, (queueProgress - 0.35f) / 0.65f));
        queueMiniHeader.setAlpha(miniAlpha);
        queueMiniHeader.setVisibility(miniAlpha > 0.02f ? View.VISIBLE : View.INVISIBLE);
        if (queueTabIndicator != null) {
            queueTabIndicator.setAlpha(queueProgress);
        }

        morphArtCard(queueProgress);
        host.onQueueChanged(queueProgress);
    }

    private void morphArtCard(float q) {
        int artW = artCard.getWidth();
        int artH = artCard.getHeight();
        if (artW <= 0 || artH <= 0) {
            return;
        }
        float targetSize = 48f * density;
        float targetScale = targetSize / artW;
        float scale = 1f + (targetScale - 1f) * q;

        float artCenterX = artCard.getLeft() + artW / 2f;
        float artCenterY = artCard.getTop() + artH / 2f;
        float targetCenterX = 16f * density + targetSize / 2f;
        float targetCenterY = 14f * density + targetSize / 2f;

        artCard.setScaleX(scale);
        artCard.setScaleY(scale);
        artCard.setTranslationX((targetCenterX - artCenterX) * q);
        artCard.setTranslationY((targetCenterY - artCenterY) * q);
    }

    private void attachMiniPlayerDrag() {
        miniPlayer.setOnTouchListener(new View.OnTouchListener() {
            private float startY;
            private boolean dragging;
            private VelocityTracker tracker;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    startY = event.getRawY();
                    dragging = false;
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(event);
                    return true;
                }
                if (tracker != null) {
                    tracker.addMovement(event);
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dy = startY - event.getRawY();
                    if (!dragging && dy > touchSlop) {
                        dragging = true;
                        overlay.setVisibility(View.VISIBLE);
                    }
                    if (dragging) {
                        int h = Math.max(1, ((View) overlay.getParent()).getHeight());
                        applyExpandProgress(dy / h);
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (!dragging && action == MotionEvent.ACTION_UP) {
                        animateExpand(true);
                    } else if (dragging && tracker != null) {
                        tracker.computeCurrentVelocity(1000);
                        float vy = tracker.getYVelocity();
                        boolean expand = vy < -600f || (vy <= 600f && expandProgress > 0.22f);
                        animateExpand(expand);
                    }
                    if (tracker != null) {
                        tracker.recycle();
                        tracker = null;
                    }
                    return true;
                }
                return false;
            }
        });
    }

    private void attachCollapseDrag() {
        topBar.setOnTouchListener(new View.OnTouchListener() {
            private float startY;
            private float startProgress;
            private boolean dragging;
            private VelocityTracker tracker;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    startY = event.getRawY();
                    startProgress = expandProgress;
                    dragging = false;
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(event);
                    return false;
                }
                if (tracker != null) {
                    tracker.addMovement(event);
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dy = event.getRawY() - startY;
                    if (!dragging && dy > touchSlop) {
                        dragging = true;
                        overlay.setVisibility(View.VISIBLE);
                    }
                    if (dragging) {
                        int h = Math.max(1, overlay.getHeight());
                        applyExpandProgress(startProgress - (dy / h));
                        return true;
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (dragging) {
                        tracker.computeCurrentVelocity(1000);
                        float vy = tracker.getYVelocity();
                        boolean collapse = vy > 700f || expandProgress < 0.78f;
                        animateExpand(!collapse);
                        recycleTracker();
                        return true;
                    }
                    recycleTracker();
                }
                return false;
            }

            private void recycleTracker() {
                if (tracker != null) {
                    tracker.recycle();
                    tracker = null;
                }
            }
        });
    }

    private void attachQueueDrag() {
        View.OnTouchListener dragListener = new View.OnTouchListener() {
            private float startY;
            private float startQ;
            private boolean dragging;
            private VelocityTracker tracker;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    startY = event.getRawY();
                    startQ = queueProgress;
                    dragging = false;
                    tracker = VelocityTracker.obtain();
                    tracker.addMovement(event);
                    return true;
                }
                if (tracker != null) {
                    tracker.addMovement(event);
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dy = event.getRawY() - startY;
                    if (!dragging && Math.abs(dy) > touchSlop) {
                        dragging = true;
                    }
                    if (dragging) {
                        float range = Math.max(1f, queueSheet.getHeight() - 52f * density);
                        applyQueueProgress(startQ - (dy / range));
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (!dragging && action == MotionEvent.ACTION_UP) {
                        animateQueue(queueProgress < 0.5f);
                    } else if (dragging && tracker != null) {
                        tracker.computeCurrentVelocity(1000);
                        float vy = tracker.getYVelocity();
                        boolean open = vy < -600f || (vy <= 600f && queueProgress > 0.45f);
                        animateQueue(open);
                    }
                    if (tracker != null) {
                        tracker.recycle();
                        tracker = null;
                    }
                    return true;
                }
                return false;
            }
        };
        queueHandle.setOnTouchListener(dragListener);
        queueMiniHeader.setOnTouchListener(dragListener);
    }

    private void attachArtGestures() {
        artCard.setOnTouchListener(new View.OnTouchListener() {
            private static final int MODE_NONE = 0;
            private static final int MODE_HORIZONTAL = 1;
            private static final int MODE_VERTICAL = 2;

            private float downX;
            private float downY;
            private int mode;
            private int startVolume;
            private int maxVolume;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (queueProgress > 0.2f) {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        animateQueue(false);
                    }
                    return true;
                }
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = event.getRawX();
                    downY = event.getRawY();
                    mode = MODE_NONE;
                    AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        maxVolume = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                        startVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - downX;
                    float dy = event.getRawY() - downY;
                    if (mode == MODE_NONE) {
                        if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                            mode = MODE_HORIZONTAL;
                        } else if (Math.abs(dy) > touchSlop) {
                            mode = MODE_VERTICAL;
                        }
                    }
                    if (mode == MODE_HORIZONTAL) {
                        artCard.setTranslationX(dx * 0.7f);
                        artCard.setAlpha(Math.max(0.45f, 1f - Math.abs(dx) / (320f * density)));
                    } else if (mode == MODE_VERTICAL) {
                        applyVolumeDelta(-dy / Math.max(160f * density, artCard.getHeight()));
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (mode == MODE_HORIZONTAL) {
                        float dx = event.getRawX() - downX;
                        float threshold = 68f * density;
                        if (action == MotionEvent.ACTION_UP && Math.abs(dx) > threshold) {
                            if (dx < 0f) {
                                host.onSkipNext();
                            } else {
                                host.onSkipPrevious();
                            }
                        }
                        artCard.animate().translationX(0f).alpha(1f).setDuration(180L).start();
                    }
                    mode = MODE_NONE;
                    return true;
                }
                return false;
            }

            private void applyVolumeDelta(float fraction) {
                AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                if (am == null || maxVolume <= 0) {
                    return;
                }
                int target = Math.max(0, Math.min(maxVolume,
                        Math.round(startVolume + fraction * maxVolume)));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                int pct = Math.round((target * 100f) / maxVolume);
                showVolumeOsd(pct);
            }
        });
    }

    private void fadeOutOsd() {
        if (volumeOsd != null) {
            volumeOsd.animate().alpha(0f).setDuration(180L).withEndAction(() -> {
                volumeOsd.setVisibility(View.GONE);
                volumeOsd.setAlpha(1f);
            }).start();
        }
    }

    private void showVolumeOsd(int percent) {
        if (volumeOsd == null) {
            return;
        }
        handler.removeCallbacks(hideOsd);
        volumeOsd.animate().cancel();
        volumeOsd.setAlpha(1f);
        volumeOsd.setText(context.getString(R.string.audio_volume_percent, percent));
        volumeOsd.setVisibility(View.VISIBLE);
        handler.postDelayed(hideOsd, OSD_HIDE_MS);
    }
}
