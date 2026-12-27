package com.winlator.widget;

/**
 * Recognises taps and two-finger gestures on the look side of shooter mode.
 * The first finger still drags to look; looking pauses while a second finger is down.
 */
final class LookGestureDetector {
    enum Gesture { NONE, TAP, TWO_FINGER_TAP, SWIPE_UP, SWIPE_DOWN }

    static final long TAP_TIMEOUT_MS = 220;
    private static final int INVALID_POINTER_ID = -1;

    private final float touchSlop;
    private final float swipeStep;
    private int firstId = INVALID_POINTER_ID;
    private int secondId = INVALID_POINTER_ID;
    private long firstDownTime, secondDownTime;
    private float firstStartX, firstStartY, firstX, firstY;
    private float secondStartX, secondStartY, secondX, secondY;
    // Finger positions when the second finger landed or the last swipe step fired.
    private float firstSwipeY, secondSwipeY;
    private boolean firstMoved;
    private boolean pairMoved;
    private boolean hadSecondFinger;

    LookGestureDetector(float touchSlop, float swipeStep) {
        this.touchSlop = touchSlop;
        this.swipeStep = swipeStep;
    }

    void startFirst(int pointerId, float x, float y, long time) {
        reset();
        firstId = pointerId;
        firstDownTime = time;
        firstStartX = firstX = x;
        firstStartY = firstY = y;
    }

    boolean startSecond(int pointerId, float x, float y, long time) {
        if (firstId == INVALID_POINTER_ID || secondId != INVALID_POINTER_ID) return false;
        secondId = pointerId;
        secondDownTime = time;
        secondStartX = secondX = x;
        secondStartY = secondY = y;
        firstStartX = firstX;
        firstStartY = firstY;
        firstSwipeY = firstY;
        secondSwipeY = y;
        pairMoved = false;
        hadSecondFinger = true;
        return true;
    }

    boolean isTracking() {
        return firstId != INVALID_POINTER_ID;
    }

    boolean ownsSecond(int pointerId) {
        return secondId != INVALID_POINTER_ID && secondId == pointerId;
    }

    boolean isLookPaused() {
        return firstId != INVALID_POINTER_ID && secondId != INVALID_POINTER_ID;
    }

    Gesture move(int pointerId, float x, float y) {
        if (pointerId == firstId) {
            firstX = x;
            firstY = y;
            if (beyondSlop(x - firstStartX, y - firstStartY)) {
                firstMoved = true;
                if (secondId != INVALID_POINTER_ID) pairMoved = true;
            }
        }
        else if (pointerId == secondId) {
            secondX = x;
            secondY = y;
            if (beyondSlop(x - secondStartX, y - secondStartY)) pairMoved = true;
        }
        else return Gesture.NONE;

        if (!isLookPaused()) return Gesture.NONE;
        float firstDelta = firstY - firstSwipeY;
        float secondDelta = secondY - secondSwipeY;
        // Both fingers must travel the same way, so a resting finger can't trigger it.
        boolean up = firstDelta <= -swipeStep && secondDelta <= -swipeStep;
        boolean down = firstDelta >= swipeStep && secondDelta >= swipeStep;
        if (!up && !down) return Gesture.NONE;
        firstSwipeY = firstY;
        secondSwipeY = secondY;
        return up ? Gesture.SWIPE_UP : Gesture.SWIPE_DOWN;
    }

    Gesture release(int pointerId, long time) {
        if (pointerId == secondId) {
            boolean tap = firstId != INVALID_POINTER_ID && !pairMoved && time - secondDownTime <= TAP_TIMEOUT_MS;
            secondId = INVALID_POINTER_ID;
            return tap ? Gesture.TWO_FINGER_TAP : Gesture.NONE;
        }
        if (pointerId != firstId) return Gesture.NONE;

        Gesture gesture = Gesture.NONE;
        if (secondId != INVALID_POINTER_ID) {
            if (!pairMoved && time - secondDownTime <= TAP_TIMEOUT_MS) gesture = Gesture.TWO_FINGER_TAP;
            pairMoved = true;
        }
        else if (!hadSecondFinger && !firstMoved && time - firstDownTime <= TAP_TIMEOUT_MS) {
            gesture = Gesture.TAP;
        }
        firstId = INVALID_POINTER_ID;
        return gesture;
    }

    void reset() {
        firstId = INVALID_POINTER_ID;
        secondId = INVALID_POINTER_ID;
        firstMoved = false;
        pairMoved = false;
        hadSecondFinger = false;
    }

    private boolean beyondSlop(float dx, float dy) {
        return dx * dx + dy * dy > touchSlop * touchSlop;
    }
}
