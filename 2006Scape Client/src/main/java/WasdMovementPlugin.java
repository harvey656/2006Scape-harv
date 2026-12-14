import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * WASD movement. W/S walk forward/back relative to the camera, A/D strafe.
 * Arrow keys still rotate the camera.
 *
 * Chat: press Enter to start typing (WASD pauses), Enter or Escape to go back to walking.
 * While walking mode is active, letters/digits are swallowed so they don't leak into chat.
 */
public class WasdMovementPlugin extends ClientPlugin {

    private static final long REISSUE_MS = 350;

    private boolean w, a, s, d;
    private boolean typing;
    private boolean moving;
    private int lastDx, lastDy;
    private long lastIssueMs;

    private boolean cameraRelative = true;
    private int lookahead = 5;

    @Override
    public String getName() {
        return "WASD Movement";
    }

    @Override
    public String getDescription() {
        return "Walk with WASD. Enter toggles chat typing.";
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public List<PluginConfigItem> getConfigItems() {
        List<PluginConfigItem> items = new ArrayList<>();
        items.add(new PluginConfigItem("cameraRelative", "Camera relative",
                "W walks away from the camera (off = W is always north)", true));
        items.add(new PluginConfigItem("lookahead", "Lookahead tiles",
                "How far ahead each walk command targets", 5, 2, 10));
        return items;
    }

    @Override
    public void onConfigChanged(String key, Object value) {
        if ("cameraRelative".equals(key)) {
            cameraRelative = Boolean.parseBoolean(String.valueOf(value));
        } else if ("lookahead".equals(key)) {
            lookahead = value instanceof Number ? ((Number) value).intValue() : Integer.parseInt(String.valueOf(value));
        }
    }

    @Override
    public void onStart(PluginContext ctx) {
        super.onStart(ctx);
        releaseAll();
    }

    @Override
    public void onStop() {
        releaseAll();
    }

    @Override
    public void onLogout() {
        releaseAll();
        typing = false;
    }

    private void releaseAll() {
        w = a = s = d = false;
        moving = false;
    }

    /** True when the game wants raw text (amount prompts, name entry, plugin search box...). */
    private boolean textInputActive() {
        if (ctx == null || !ctx.isLoggedIn()) return true;
        Game g = ctx.getGame();
        return g.messagePromptRaised || g.inputDialogState != 0 || PluginPanelUI.isSearchFocused();
    }

    @Override
    public boolean onKeyPressed(int keyCode, char keyChar) {
        if (ctx == null || !ctx.isLoggedIn()) return false;

        if (keyCode == KeyEvent.VK_ENTER) {
            if (!textInputActive()) typing = !typing; // let Enter through either way
            return false;
        }
        if (keyCode == KeyEvent.VK_ESCAPE) {
            typing = false;
            return false;
        }
        if (typing || textInputActive()) return false;

        boolean down = true;
        switch (keyCode) {
            case KeyEvent.VK_W: w = down; return true;
            case KeyEvent.VK_A: a = down; return true;
            case KeyEvent.VK_S: s = down; return true;
            case KeyEvent.VK_D: d = down; return true;
            default: break;
        }
        // Swallow other plain characters so they don't open the chat line.
        // Arrows, F-keys, backspace etc. have no printable char and pass through.
        return keyChar >= 32 && keyChar < 127 && !isModifierDown();
    }

    private boolean isModifierDown() {
        Game g = ctx.getGame();
        return g.ctrlDown;
    }

    @Override
    public void onKeyReleased(int keyCode, char keyChar) {
        switch (keyCode) {
            case KeyEvent.VK_W: w = false; break;
            case KeyEvent.VK_A: a = false; break;
            case KeyEvent.VK_S: s = false; break;
            case KeyEvent.VK_D: d = false; break;
            default: break;
        }
    }

    @Override
    public void onGameTick() {
        if (ctx == null || !ctx.isLoggedIn()) return;
        Game g = ctx.getGame();
        if (!g.awtFocus || typing || textInputActive()) {
            releaseAll();
            return;
        }

        int fwd = (w ? 1 : 0) - (s ? 1 : 0);
        int right = (d ? 1 : 0) - (a ? 1 : 0);

        if (fwd == 0 && right == 0) {
            if (moving) {
                moving = false;
                // Walk to our current tile to cancel the queued path.
                ctx.walkTo(ctx.getPlayerX(), ctx.getPlayerY());
            }
            return;
        }

        // World vector. Camera looks along (-sin yaw, cos yaw); right is (cos yaw, sin yaw).
        double fx = 0, fy = 1, rx = 1, ry = 0;
        if (cameraRelative) {
            double yaw = (g.minimapInt1 & 0x7ff) * (2 * Math.PI / 2048.0);
            fx = -Math.sin(yaw);
            fy = Math.cos(yaw);
            rx = Math.cos(yaw);
            ry = Math.sin(yaw);
        }
        double vx = fx * fwd + rx * right;
        double vy = fy * fwd + ry * right;
        double len = Math.hypot(vx, vy);
        vx /= len;
        vy /= len;

        int dx = (int) Math.round(vx * lookahead);
        int dy = (int) Math.round(vy * lookahead);

        long now = System.currentTimeMillis();
        boolean changed = !moving || dx != lastDx || dy != lastDy;
        if (!changed && now - lastIssueMs < REISSUE_MS) return;

        int px = ctx.getPlayerX(), py = ctx.getPlayerY();
        // Shorten the step until the client finds a path (walls, water, map edge).
        for (int step = lookahead; step >= 1; step--) {
            int tx = px + (int) Math.round(vx * step);
            int ty = py + (int) Math.round(vy * step);
            if (tx == px && ty == py) continue;
            if (ctx.walkTo(tx, ty)) break;
        }
        moving = true;
        lastDx = dx;
        lastDy = dy;
        lastIssueMs = now;
    }
}
