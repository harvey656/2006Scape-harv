import java.awt.AWTException;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Point;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Third-person camera controls.
 *
 * Free mode:   hold the right mouse button in the game view and drag to orbit/tilt.
 *              A right-click without dragging still opens the context menu.
 * Locked mode: press ` (backquote) to hide the cursor and steer the camera with plain mouse movement.
 *              Left/right click act on whatever is under the crosshair. Hold Alt to use the cursor
 *              (inventory, tabs); it is also released automatically for menus, interfaces, dialogs and
 *              typing. Press ` again to leave locked mode.
 */
public class ThirdPersonCameraPlugin extends ClientPlugin {

    private static final int DRAG_THRESHOLD_PX = 4;
    private static final int RECENTER_DISTANCE = 120;
    private static final long WARP_TIMEOUT_MS = 100;

    // config
    private int sensitivity = 3;
    private boolean invertY = false;
    private int distance = 3;
    private int minPitch = 128;

    // free-mode right drag
    private boolean armed;
    private boolean dragging;
    private int pressX, pressY, lastX, lastY;

    // locked mode
    private boolean lockWanted;
    private boolean locked;
    private boolean altDown;
    private boolean warpPending;
    private long warpAtMs;
    private Robot robot;
    private boolean robotFailed;
    private Cursor blankCursor;

    @Override
    public String getName() {
        return "Third Person Camera";
    }

    @Override
    public String getDescription() {
        return "Right-drag to orbit; ` toggles locked mouse-look. Alt frees the cursor.";
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public List<PluginConfigItem> getConfigItems() {
        List<PluginConfigItem> items = new ArrayList<>();
        items.add(new PluginConfigItem("sensitivity", "Mouse sensitivity", "Camera turn speed", 3, 1, 10));
        items.add(new PluginConfigItem("invertY", "Invert vertical", "Move mouse up to look down", false));
        items.add(new PluginConfigItem("distance", "Camera distance", "How far behind the character (the mouse wheel also changes this)", 3, 0, 12));
        items.add(new PluginConfigItem("minPitch", "Lowest camera angle", "Lower = flatter, more over-the-shoulder view (128 is the classic limit)", 128, 64, 200));
        return items;
    }

    @Override
    public void onConfigChanged(String key, Object value) {
        int v;
        if (value instanceof Boolean) {
            v = ((Boolean) value) ? 1 : 0;
        } else if (value instanceof Number) {
            v = ((Number) value).intValue();
        } else {
            String str = String.valueOf(value);
            v = "true".equalsIgnoreCase(str) ? 1 : "false".equalsIgnoreCase(str) ? 0 : Integer.parseInt(str);
        }
        switch (key) {
            case "sensitivity": sensitivity = v; break;
            case "invertY": invertY = v != 0; break;
            case "distance":
                distance = v;
                Game.zoom = Math.max(-1, Math.min(Game.getMaxZoom(), v));
                break;
            case "minPitch":
                minPitch = v;
                Game.cameraMinPitch = v;
                break;
            default: break;
        }
    }

    @Override
    public void onStart(PluginContext ctx) {
        super.onStart(ctx);
        Game.cameraMinPitch = minPitch;
        Game.zoom = Math.max(-1, Math.min(Game.getMaxZoom(), distance));
    }

    @Override
    public void onStop() {
        Game.cameraMinPitch = 128;
        armed = dragging = false;
        lockWanted = false;
        applyLock(false);
    }

    @Override
    public void onLogout() {
        lockWanted = false;
        applyLock(false);
    }

    // ---------------------------------------------------------------- geometry

    /** Crosshair position in window coordinates (also the point the cursor is parked on). */
    private int[] center() {
        if (ClientSettings.isDesktopModern()) {
            return new int[] { ModernLayout.windowWidth / 2, ModernLayout.windowHeight / 2 };
        }
        return new int[] { 260, 171 }; // middle of the fixed 4..516 x 4..338 game view
    }

    private boolean inViewport(int x, int y) {
        if (ClientSettings.isDesktopModern()) {
            return ModernLayout.hit(x, y) == ModernLayout.TARGET_VIEWPORT;
        }
        return x >= 4 && x < 516 && y >= 4 && y < 338;
    }

    private void rotate(int dx, int dy) {
        Game g = ctx.getGame();
        g.minimapInt1 = (g.minimapInt1 - (int) Math.round(dx * sensitivity / 2.0)) & 0x7ff;
        int pitchDelta = (int) Math.round(dy * sensitivity / 3.0);
        int pitch = g.anInt1184 + (invertY ? -pitchDelta : pitchDelta);
        g.anInt1184 = Math.max(Game.cameraMinPitch, Math.min(Game.cameraMaxPitch, pitch));
    }

    // ---------------------------------------------------------------- locked mode

    private boolean mustFreeCursor() {
        if (ctx == null || !ctx.isLoggedIn()) return true;
        Game g = ctx.getGame();
        return altDown
                || !g.awtFocus
                || g.menuOpen
                || g.openInterfaceID != -1
                || g.backDialogID != -1
                || g.messagePromptRaised
                || g.inputDialogState != 0
                || (g.inputString != null && g.inputString.length() > 0)
                || PluginPanelUI.isSearchFocused();
    }

    private Robot robot() {
        if (robot == null && !robotFailed) {
            try {
                robot = new Robot();
            } catch (AWTException | SecurityException | java.awt.HeadlessException e) {
                robotFailed = true;
            }
        }
        return robot;
    }

    private void warpToCenter() {
        Robot r = robot();
        Component comp = ctx.getGame().getGameComponent();
        if (r == null || comp == null) return;
        try {
            Point origin = comp.getLocationOnScreen();
            int[] c = center();
            warpPending = true;
            warpAtMs = System.currentTimeMillis();
            r.mouseMove(origin.x + c[0], origin.y + c[1]);
        } catch (Exception e) {
            warpPending = false;
        }
    }

    private void applyLock(boolean lock) {
        if (lock == locked) return;
        locked = lock;
        if (ctx == null) return;
        Component comp = ctx.getGame().getGameComponent();
        if (lock) {
            if (robot() == null) {
                locked = false;
                lockWanted = false;
                ctx.getGame().pushMessage("Locked mouse-look needs screen-control permission and isn't available here.", 0, "");
                return;
            }
            if (blankCursor == null) {
                blankCursor = Toolkit.getDefaultToolkit().createCustomCursor(
                        new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), new Point(0, 0), "blank");
            }
            if (comp != null) comp.setCursor(blankCursor);
            int[] c = center();
            lastX = c[0];
            lastY = c[1];
            warpToCenter();
        } else {
            if (comp != null) comp.setCursor(Cursor.getDefaultCursor());
            warpPending = false;
            // Put the real cursor where the crosshair was, so menus open under it.
            if (ctx.isLoggedIn()) warpToCenter();
            warpPending = false;
        }
    }

    @Override
    public boolean onKeyPressed(int keyCode, char keyChar) {
        if (keyCode == KeyEvent.VK_ALT) {
            altDown = true;
            return false;
        }
        if (keyCode == KeyEvent.VK_BACK_QUOTE && ctx != null && ctx.isLoggedIn()
                && !ctx.getGame().messagePromptRaised && ctx.getGame().inputDialogState == 0
                && (ctx.getGame().inputString == null || ctx.getGame().inputString.isEmpty())) {
            lockWanted = !lockWanted;
            if (!lockWanted) applyLock(false);
            return true;
        }
        return false;
    }

    @Override
    public void onKeyReleased(int keyCode, char keyChar) {
        if (keyCode == KeyEvent.VK_ALT) altDown = false;
    }

    @Override
    public void onGameTick() {
        if (ctx == null) return;
        boolean want = lockWanted && !mustFreeCursor();
        if (want != locked) applyLock(want);
        if (locked) {
            // Keep the game's hover/targeting pinned to the crosshair.
            Game g = ctx.getGame();
            int[] c = center();
            g.mouseX = c[0];
            g.mouseY = c[1];
            if (warpPending && System.currentTimeMillis() - warpAtMs > WARP_TIMEOUT_MS) {
                warpPending = false;
            }
        }
    }

    @Override
    public boolean onMouseMoved(int x, int y) {
        if (!locked) return false;
        int[] c = center();
        if (warpPending) {
            if (Math.abs(x - c[0]) <= 2 && Math.abs(y - c[1]) <= 2) {
                warpPending = false;
                lastX = x;
                lastY = y;
            }
            return true;
        }
        rotate(x - lastX, y - lastY);
        lastX = x;
        lastY = y;
        if (Math.abs(x - c[0]) > RECENTER_DISTANCE || Math.abs(y - c[1]) > RECENTER_DISTANCE) {
            warpToCenter();
        }
        return true;
    }

    @Override
    public void onRenderOverlay(PluginGraphics g) {
        if (!locked) return;
        int[] c = center();
        int cx = c[0], cy = c[1];
        g.drawHorizontalLine(cx - 6, cy, 4, 0xffffff);
        g.drawHorizontalLine(cx + 3, cy, 4, 0xffffff);
        g.drawVerticalLine(cx, cy - 6, 4, 0xffffff);
        g.drawVerticalLine(cx, cy + 3, 4, 0xffffff);
    }

    // ---------------------------------------------------------------- mouse buttons

    @Override
    public boolean onMousePressed(int button, int x, int y) {
        if (ctx == null || !ctx.isLoggedIn()) return false;
        Game g = ctx.getGame();

        if (locked) {
            // The cursor may have drifted slightly; act on the crosshair instead.
            if (button == MouseEvent.BUTTON1 || button == MouseEvent.BUTTON3) {
                int[] c = center();
                g.replayPress(button, c[0], c[1]);
                return true;
            }
            return false;
        }

        if (button != MouseEvent.BUTTON3 || g.menuOpen || !inViewport(x, y)) return false;
        armed = true;
        dragging = false;
        pressX = lastX = x;
        pressY = lastY = y;
        return true; // hold the press back until we know if this is a click or a drag
    }

    @Override
    public boolean onMouseDragged(int x, int y) {
        if (locked) return onMouseMoved(x, y); // left button held while looking around
        if (!armed) return false;
        if (!dragging) {
            if (Math.abs(x - pressX) < DRAG_THRESHOLD_PX && Math.abs(y - pressY) < DRAG_THRESHOLD_PX) return true;
            dragging = true;
            lastX = pressX;
            lastY = pressY;
        }
        rotate(x - lastX, y - lastY);
        lastX = x;
        lastY = y;
        return true;
    }

    @Override
    public void onMouseReleased(int button, int x, int y) {
        if (button != MouseEvent.BUTTON3 || !armed) return;
        boolean wasDrag = dragging;
        armed = false;
        dragging = false;
        if (!wasDrag && ctx != null && ctx.isLoggedIn()) {
            ctx.getGame().replayRightPress(pressX, pressY);
        }
    }
}
