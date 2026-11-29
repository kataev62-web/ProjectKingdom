package ru.projectkingdom.map;
import java.util.LinkedHashSet;
import java.util.List;

/** Selection is in world coordinates; overview cells are never parcels. */
public final class KingdomChunkSelection {
    private final LinkedHashSet<KingdomCityMapContract.Chunk> selected = new LinkedHashSet<>();
    private String dimension = "";
    public void dimension(String value) {
        if (!dimension.equals(value)) { selected.clear(); dimension = value; }
    }
    public boolean click(int centerX, int centerZ, int scale, int col, int row, boolean additive) {
        if (scale != 1 || dimension.isBlank() || col < 0 || row < 0
                || col >= KingdomGraphicAtlasData.COLUMNS || row >= KingdomGraphicAtlasData.ROWS) return false;
        var chunk = new KingdomCityMapContract.Chunk(dimension,
                centerX - KingdomGraphicAtlasData.COLUMNS / 2 + col,
                centerZ - KingdomGraphicAtlasData.ROWS / 2 + row);
        if (!additive) selected.clear();
        if (additive && selected.remove(chunk)) return true;
        if (selected.size() >= KingdomCityMapContract.MAX_SELECTION) return false;
        selected.add(chunk); return true;
    }
    public boolean contains(int x, int z) {
        return selected.contains(new KingdomCityMapContract.Chunk(dimension,x,z));
    }
    public List<KingdomCityMapContract.Chunk> chunks() { return List.copyOf(selected); }
    public void clear() { selected.clear(); }
}
