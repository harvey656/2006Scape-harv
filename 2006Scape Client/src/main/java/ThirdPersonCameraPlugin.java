import java.util.ArrayList;
import java.util.List;

/**
 * Third-person camera controls.
 *  - Hold the right mouse button in the game view and drag to orbit (yaw) and tilt (pitch).
 *    A right-click without dragging still opens the context menu.
 *  - Configurable sensitivity, invert-Y, follow distance and lowest camera angle.
 * The middle-mouse drag, arrow keys and mouse wheel zoom keep working.
 */
public class ThirdPersonCameraPlugin extends ClientPlugin {

    private static final int DRAG_THRESHOLD_PX = 4;

    private int sensitivity = 3;
    private boolean invertY = false;
    private int distance = 3;
    private int minPitch = 128;

    private boolean armed;
    private boolean dragging;
    private int pressX, pressY, lastX, lastY;

    @Override
    public String getName() {
        return "Third Person Camera";
    }

    @Override
    public String getDescription() {
        return "Right-drag to orbit and tilt the camera, with adjustable distance and angle.";
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public List<PluginConfigItem> getConfigItems() {
        List<PluginConfigItem> items = new ArrayList<>();
        items.add(new PluginConfigItem("sensitivity", "Mouse sensitivity", "Camera turn speed for right-drag", 3, 1, 10));
        items.add(new PluginConfigItem("invertY", "Invert vertical", "Drag up to look down", false));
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
    }

    private boolean inViewport(int x, int y) {
        if (ClientSettings.isDesktopModern()) {
            return ModernLayout.hit(x, y) == ModernLayout.TARGET_VIEWPORT;
        }
        return x >= 4 && x < 516 && y >= 4 && y < 338;
    }

    @Override
    public boolean onMousePressed(int button, int x, int y) {
        if (button != java.awt.event.MouseEvent.BUTTON3 || ctx == null || !ctx.isLoggedIn()) return false;
        Game g = ctx.getGame();
        if (g.menuOpen || !inViewport(x, y)) return false;
        armed = true;
        dragging = false;
        pressX = lastX = x;
        pressY = lastY = y;
        return true; // hold the press back until we know if this is a click or a drag
    }

    @Override
    public boolean onMouseDragged(int x, int y) {
        if (!armed) return false;
        if (!dragging) {
            if (Math.abs(x - pressX) < DRAG_THRESHOLD_PX && Math.abs(y - pressY) < DRAG_THRESHOLD_PX) return true;
            dragging = true;
            lastX = pressX;
            lastY = pressY;
        }
        int dx = x - lastX;
        int dy = y - lastY;
        lastX = x;
        lastY = y;

        Game g = ctx.getGame();
        // Dragging right turns the view right (yaw decreases), like the stock middle-drag.
        g.minimapInt1 = (g.minimapInt1 - (int) Math.round(dx * sensitivity / 2.0)) & 0x7ff;
        int pitchDelta = (int) Math.round(dy * sensitivity / 3.0);
        int pitch = g.anInt1184 + (invertY ? -pitchDelta : pitchDelta);
        g.anInt1184 = Math.max(Game.cameraMinPitch, Math.min(Game.cameraMaxPitch, pitch));
        return true;
    }

    @Override
    public void onMouseReleased(int button, int x, int y) {
        if (button != java.awt.event.MouseEvent.BUTTON3 || !armed) return;
        boolean wasDrag = dragging;
        armed = false;
        dragging = false;
        if (!wasDrag && ctx != null && ctx.isLoggedIn()) {
            ctx.getGame().replayRightPress(pressX, pressY);
        }
    }
}
