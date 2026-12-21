// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

@SuppressWarnings("deprecation") // Nodes still need to be recycled on Android 10.
public final class CallAccessibilityService extends AccessibilityService {
    private static final long WAIT_MS = 9000;
    private static final long POLL_MS = 300;
    private static CallAccessibilityService connected;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::poll;
    private Request pending;

    static boolean ready() {
        return connected != null;
    }

    static void cancel() {
        if (connected != null) {
            connected.clearRequest();
        }
    }

    static void request(String appId, String button, String navigation, String anchor, boolean end) {
        if (connected == null || button.trim().isEmpty()) {
            return;
        }
        connected.clearRequest();
        connected.pending = new Request(appId, button, navigation, anchor, end);
        connected.handler.postDelayed(connected.poll, POLL_MS);
    }

    @Override protected void onServiceConnected() {
        connected = this;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // Inspection happens on a bounded timer after an explicit tap.
    }

    @Override public void onInterrupt() {
        clearRequest();
    }

    @Override public void onDestroy() {
        clearRequest();
        if (connected == this) {
            connected = null;
        }
        super.onDestroy();
    }

    private void clearRequest() {
        pending = null;
        handler.removeCallbacks(poll);
    }

    private void poll() {
        Request request = pending;
        if (request == null) {
            return;
        }
        if (getSystemService(KeyguardManager.class).isKeyguardLocked()) {
            clearRequest();
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        CharSequence foreground = root == null ? null : root.getPackageName();
        boolean inTarget = foreground != null && request.appId.contentEquals(foreground);
        try {
            if (inTarget) {
                request.seenTarget = true;
                if (tryControl(root, request)) {
                    clearRequest();
                    return;
                }
            } else if (request.seenTarget && foreground != null) {
                clearRequest();
                return;
            }
        } finally {
            if (root != null) {
                root.recycle();
            }
        }

        if (SystemClock.uptimeMillis() >= request.deadline) {
            if (inTarget) {
                Toast.makeText(this, request.end
                        ? "끊기 버튼을 찾지 못했어요. 공식 앱에서 통화를 확인하세요."
                        : "통화 버튼을 찾지 못했어요. 공식 앱에서 직접 누르세요.",
                        Toast.LENGTH_LONG).show();
            }
            clearRequest();
            return;
        }
        handler.postDelayed(poll, POLL_MS);
    }

    private boolean tryControl(AccessibilityNodeInfo root, Request request) {
        boolean anchored = request.anchor.isEmpty()
                ? request.navigation.isEmpty() || request.navigated
                : contains(root, request.anchor, request.appId);
        if (anchored && clickOnlyMatch(root, request.button, request.appId)) {
            return true;
        }
        if (!request.navigated && !request.navigation.isEmpty()) {
            request.navigated = clickOnlyMatch(root, request.navigation, request.appId);
        }
        return false;
    }

    private boolean contains(AccessibilityNodeInfo root, Set<String> terms, String appId) {
        try (Scan scan = new Scan(terms, appId, false)) {
            scan.visit(root, 0);
            return scan.count > 0;
        }
    }

    private boolean clickOnlyMatch(AccessibilityNodeInfo root, Set<String> terms, String appId) {
        try (Scan scan = new Scan(terms, appId, true)) {
            scan.visit(root, 0);
            return scan.complete && scan.count == 1
                    && scan.match.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
    }

    private static final class Scan implements AutoCloseable {
        final Set<String> terms;
        final String appId;
        final boolean findButton;
        boolean complete = true;
        int remaining = 1600;
        int count;
        AccessibilityNodeInfo match;

        Scan(Set<String> terms, String appId, boolean findButton) {
            this.terms = terms;
            this.appId = appId;
            this.findButton = findButton;
        }

        void visit(AccessibilityNodeInfo node, int depth) {
            if (remaining-- <= 0 || depth >= 80) {
                complete = false;
                return;
            }
            boolean eligible = !node.isPassword() && !node.isEditable()
                    && node.isVisibleToUser() && node.getPackageName() != null
                    && appId.contentEquals(node.getPackageName())
                    && (!findButton || (node.isEnabled() && node.isClickable()));
            if (eligible && (matches(node.getText()) || matches(node.getContentDescription())
                    || matches(node.getViewIdResourceName()))) {
                count++;
                if (findButton && count == 1) {
                    match = AccessibilityNodeInfo.obtain(node);
                }
            }
            for (int i = 0; i < node.getChildCount() && complete
                    && count < (findButton ? 2 : 1); i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    try {
                        visit(child, depth + 1);
                    } finally {
                        child.recycle();
                    }
                }
            }
        }

        private boolean matches(CharSequence text) {
            return text != null && terms.contains(normalize(text.toString()));
        }

        @Override public void close() {
            if (match != null) {
                match.recycle();
            }
        }
    }

    private static Set<String> selectors(String rule) {
        Set<String> result = new LinkedHashSet<>();
        for (String part : rule.split("\\|")) {
            String value = normalize(part);
            if (!value.isEmpty()) {
                result.add(value);
            }
        }
        return result;
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static final class Request {
        final String appId;
        final Set<String> button;
        final Set<String> navigation;
        final Set<String> anchor;
        final boolean end;
        final long deadline = SystemClock.uptimeMillis() + WAIT_MS;
        boolean seenTarget;
        boolean navigated;

        Request(String appId, String button, String navigation, String anchor, boolean end) {
            this.appId = appId;
            this.button = selectors(button);
            this.navigation = selectors(navigation);
            this.anchor = selectors(anchor);
            this.end = end;
        }
    }
}
