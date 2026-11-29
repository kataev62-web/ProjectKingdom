package ru.projectkingdom.map;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Detailed surface from client-loaded chunks only, no new chunk requests. */
final class KingdomLocalSurface {
    private final Map<Long,int[]> colors = new HashMap<>();
    void refresh(ClientLevel level, int cx, int cz, int scale) {
        colors.clear();
        if (level == null || scale != 1) return;
        for (int row=0; row<KingdomGraphicAtlasData.ROWS; row++)
            for (int col=0; col<KingdomGraphicAtlasData.COLUMNS; col++) {
                int x=cx-KingdomGraphicAtlasData.COLUMNS/2+col;
                int z=cz-KingdomGraphicAtlasData.ROWS/2+row;
                var chunk=level.getChunkSource().getChunk(x,z,ChunkStatus.FULL,false);
                if (chunk==null) continue;
                int[] pixels=new int[16];
                for (int dz=0;dz<4;dz++) for(int dx=0;dx<4;dx++){
                    int lx=dx*4+2,lz=dz*4+2;
                    int y=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,lx,lz);
                    if(y<level.getMinBuildHeight()||y>=level.getMaxBuildHeight()) continue;
                    var pos=new BlockPos(x*16+lx,y,z*16+lz);
                    var state=chunk.getBlockState(pos);
                    if(state.isAir()&&y>level.getMinBuildHeight()){
                        pos=pos.below();state=chunk.getBlockState(pos);
                    }
                    int rgb=state.getMapColor(level,pos).col;
                    if(!state.isAir()&&rgb!=0) pixels[dz*4+dx]=0xFF000000|rgb;
                }
                colors.put(key(x,z),pixels);
            }
    }
    int[] at(int x,int z){return colors.get(key(x,z));}
    private static long key(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
}
