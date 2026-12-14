import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shows XP gained and XP/hour for each skill trained this session.
 * Type ::xpreset to clear the session.
 */
public class XpTrackerPlugin extends ClientPlugin {

    private static final int MAX_ROWS = 6;
    private final long[] gained = new long[SkillID.SKILL_NAMES.length];
    private final long[] firstGainMs = new long[SkillID.SKILL_NAMES.length];
    private final long[] lastGainMs = new long[SkillID.SKILL_NAMES.length];

    private int posX = 10;
    private int posY = 40;

    @Override
    public String getName() {
        return "XP Tracker";
    }

    @Override
    public String getDescription() {
        return "Overlay with XP gained and XP/hour per skill. ::xpreset clears it.";
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public List<PluginConfigItem> getConfigItems() {
        List<PluginConfigItem> items = new ArrayList<>();
        items.add(new PluginConfigItem("x", "Overlay X", "Horizontal position", 10, 0, 800));
        items.add(new PluginConfigItem("y", "Overlay Y", "Vertical position", 40, 0, 600));
        return items;
    }

    @Override
    public void onConfigChanged(String key, Object value) {
        int v = value instanceof Number ? ((Number) value).intValue() : Integer.parseInt(String.valueOf(value));
        if ("x".equals(key)) posX = v;
        else if ("y".equals(key)) posY = v;
    }

    @Override
    public void onXpGained(int skillId, int deltaXp) {
        if (skillId < 0 || skillId >= gained.length || deltaXp <= 0) return;
        long now = System.currentTimeMillis();
        if (gained[skillId] == 0) firstGainMs[skillId] = now;
        gained[skillId] += deltaXp;
        lastGainMs[skillId] = now;
    }

    @Override
    public void onLogout() {
        reset();
    }

    @Override
    public boolean onCommand(String command, String[] args) {
        if ("xpreset".equalsIgnoreCase(command)) {
            reset();
            return true;
        }
        return false;
    }

    private void reset() {
        java.util.Arrays.fill(gained, 0);
        java.util.Arrays.fill(firstGainMs, 0);
        java.util.Arrays.fill(lastGainMs, 0);
    }

    @Override
    public void onRenderOverlay(PluginGraphics g) {
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < gained.length; i++) if (gained[i] > 0) active.add(i);
        if (active.isEmpty()) return;
        Collections.sort(active, (a, b) -> Long.compare(lastGainMs[b], lastGainMs[a]));
        if (active.size() > MAX_ROWS) active = active.subList(0, MAX_ROWS);

        int w = 170, rowH = 14, h = 18 + active.size() * rowH;
        g.fillRect(posX, posY, w, h, 0x000000, 140);
        g.drawRect(posX, posY, w, h, 0x5a4a2a);
        g.drawStringBold("XP Tracker", posX + 5, posY + 13, 0xffcc00, true);

        long now = System.currentTimeMillis();
        int y = posY + 18 + 11;
        for (int skill : active) {
            // Rate runs from the first gain to now, floored at 1 minute to avoid spikes.
            long elapsed = Math.max(60_000L, now - firstGainMs[skill]);
            long perHour = gained[skill] * 3_600_000L / elapsed;
            g.drawString(SkillID.getSkillName(skill) + " " + format(gained[skill]), posX + 5, y, 0xffffff, true);
            g.drawRightString(format(perHour) + "/hr", posX + w - 5, y, 0x80ff80);
            y += rowH;
        }
    }

    private static String format(long n) {
        if (n >= 1_000_000) return String.format("%.1fm", n / 1_000_000.0);
        if (n >= 10_000) return (n / 1000) + "k";
        return Long.toString(n);
    }
}
