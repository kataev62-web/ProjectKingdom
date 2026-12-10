package ru.projectkingdom.map;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Item;
import java.util.function.BooleanSupplier;
import org.lwjgl.glfw.GLFW;
import ru.projectkingdom.network.GraphicAtlasRequestPacket;
import ru.projectkingdom.network.OpenCityPlanFromAtlasPacket;
import ru.projectkingdom.network.OpenLandMapFromAtlasPacket;
import ru.projectkingdom.network.OpenKingdomMapsHubPacket;
import ru.projectkingdom.network.KingdomNetwork;

/**
 * Parchment-style graphical atlas. Renders from an immutable, bounded S2C
 * viewport; map clicks change only local selection, never server ownership.
 */
public final class KingdomGraphicAtlasScreen extends Screen {
    private static final int FREE = 0xFFD1C6A6;
    private static final int OWN = 0xFF5486AC;
    private static final int PLAN = 0xFFE3BB58;
    private static final int INK = 0xFF39291B;
    private static final int MUTED = 0xFF826D50;
    private static final int[] TOWN_PALETTE = {
        0xFFA96155, 0xFF799D76, 0xFFA587C0, 0xFFC18D55, 0xFF729EAA,
        0xFFBD7D8F, 0xFF98A45C, 0xFF936FBD, 0xFF8EAA95, 0xFFB39A67
    };
    private int centerX, centerZ, scaleIndex, requestId, ticks;
    /** Following is disabled when manually panning, restored by the Centre button. */
    private boolean followPlayer = true;
    private KingdomGraphicAtlasData.Layer layer = KingdomGraphicAtlasData.Layer.LAND;
    private KingdomGraphicAtlasData.Snapshot snapshot;
    private int selectedCol = -1, selectedRow = -1;
    private final KingdomChunkSelection selection = new KingdomChunkSelection();
    private final KingdomLocalSurface localSurface = new KingdomLocalSurface();
    private boolean grid = true;
    private KingdomAtlasInfrastructure.Marker selectedMarker;
    private Integer destinationChunkX, destinationChunkZ;
    private KingdomAtlasNavigator.Route route;
    private int lastRouteChunkX = Integer.MIN_VALUE, lastRouteChunkZ = Integer.MIN_VALUE;
    private int left, top, cell, gridX, gridY, gridWidth, gridHeight, panelWidth, panelHeight;
    private int navWidth, inspectorWidth;
    private boolean mapDrag;
    private double dragStartX, dragStartY, dragEndX, dragEndY;

    public KingdomGraphicAtlasScreen() {
        this(KingdomGraphicAtlasData.Layer.LAND);
    }

    public KingdomGraphicAtlasScreen(KingdomGraphicAtlasData.Layer initialLayer) {
        super(Component.literal("Карты Project Kingdom"));
        layer = initialLayer == null ? KingdomGraphicAtlasData.Layer.LAND : initialLayer;
    }

    /** Large, icon-driven MineColonies-like layout, with a compact fallback. */
    @Override protected void init() {
        var layout=KingdomAtlasLayout.calculate(Math.max(240,width),Math.max(210,height));
        navWidth=layout.navWidth();
        inspectorWidth=layout.inspectorWidth();
        cell=layout.cell();
        gridWidth=layout.mapWidth();
        gridHeight=layout.mapHeight();
        panelWidth=layout.panelWidth();
        panelHeight=layout.panelHeight();
        left=layout.left();
        top=layout.top();
        gridX=layout.gridX();
        gridY=layout.gridY();
        int navX=left+6,navButtonWidth=navWidth-12;
        boolean tiny=panelHeight<224;
        int tabY=tiny?27:29,tabStep=tiny?21:23,tabHeight=tiny?19:21;
        int controlY=tiny?114:128,controlStep=tiny?21:23,controlHeight=tiny?19:20;
        KingdomGraphicAtlasData.Layer[] layers=KingdomGraphicAtlasData.Layer.values();
        // Four named, full-width sections replace the ambiguous 2x2 icon grid.
        // Panning is by map dragging or arrow keys, not eight cryptic buttons.
        String[] labels={"Местность","Королевства","Предприятия","Постройки"};
        Item[] icons={Items.FILLED_MAP,Items.BLUE_BANNER,Items.EMERALD,Items.BRICKS};
        for(int i=0;i<layers.length;i++){
            var chosen=layers[i];
            atlasButton(navX,top+tabY+i*tabStep,navButtonWidth,tabHeight,labels[i],icons[i],
                    ()->setLayer(chosen),()->layer==chosen);
        }
        atlasButton(navX,top+controlY,navButtonWidth,controlHeight,"Моё место",Items.ENDER_EYE,
                this::resetCenter,()->followPlayer);
        atlasButton(navX,top+controlY+controlStep,navButtonWidth,controlHeight,"Маршрут",Items.COMPASS,
                this::planSelectedRoute,()->route!=null
                        && route.status()==KingdomAtlasNavigator.Status.ROUTE);
        atlasButton(navX,top+controlY+2*controlStep,navButtonWidth,controlHeight,"Приблизить +",null,
                ()->zoom(-1),null);
        atlasButton(navX,top+controlY+3*controlStep,navButtonWidth,controlHeight,"Отдалить −",null,
                ()->zoom(1),null);

        if(inspectorWidth>0){
            int x=gridX+gridWidth+8,w=inspectorWidth-13;
            int halfW=(w-4)/2;
            atlasButton(x,top+panelHeight-50,w,20,"Границы города",Items.MAP,
                    ()->KingdomNetwork.CHANNEL.sendToServer(new OpenCityPlanFromAtlasPacket()),null);
            atlasButton(x,top+panelHeight-26,halfW,20,"Участки",Items.GRASS_BLOCK,
                    ()->setLayer(KingdomGraphicAtlasData.Layer.LAND),null);
            atlasButton(x+halfW+4,top+panelHeight-26,w-halfW-4,20,"Меню",Items.BOOK,
                    ()->KingdomNetwork.CHANNEL.sendToServer(new OpenKingdomMapsHubPacket()),null);
            // Real land actions of the selected parcel. The server resolves every right.
            atlasButton(x,top+80,halfW,18,"Цена: "+LEASE_PRICES[leasePriceIndex],Items.GOLD_INGOT,
                    this::cycleLeasePrice,null);
            atlasButton(x+halfW+4,top+80,w-halfW-4,18,"Аренда",Items.OAK_SIGN,
                    ()->sendLandAction(ru.projectkingdom.network.AtlasLandActionPacket.LEASE),null);
            atlasButton(x,top+100,w,18,"Зарезервировать",Items.MAP,
                    ()->sendLandAction(ru.projectkingdom.network.AtlasLandActionPacket.RESERVE),null);
        }else{
            atlasButton(navX,top+5,navButtonWidth,20,"Меню",Items.BOOK,
                    ()->KingdomNetwork.CHANNEL.sendToServer(new OpenKingdomMapsHubPacket()),null);
            atlasButton(gridX+gridWidth-106,top+4,52,20,"Город",null,
                    ()->KingdomNetwork.CHANNEL.sendToServer(new OpenCityPlanFromAtlasPacket()),null);
            atlasButton(gridX+gridWidth-52,top+4,52,20,"Земли",null,
                    ()->KingdomNetwork.CHANNEL.sendToServer(new OpenLandMapFromAtlasPacket()),null);
        }
        if(requestId==0)resetCenter();
        else request();
    }

    private void atlasButton(int x,int y,int w,int h,String label,Item icon,
                             Runnable action,BooleanSupplier chosen){
        addRenderableWidget(new KingdomAtlasSkin.AtlasButton(
                x,y,w,h,label,icon,action,chosen));
    }
    /** Prices the owner may ask for on the map. */
    private static final long[] LEASE_PRICES={25,50,100,250,500,1000,2500,5000,10000};
    private int leasePriceIndex=2;
    private void cycleLeasePrice(){
        leasePriceIndex=(leasePriceIndex+1)%LEASE_PRICES.length;
        request();
    }
    /** Chunk of the selected cell; the server re-checks every right of that parcel. */
    private int[] selectedChunk(){
        if(snapshot==null||selectedCol<0||selectedRow<0)return null;
        int x=centerX-(KingdomGraphicAtlasData.COLUMNS/2)+selectedCol*snapshot.scale();
        int z=centerZ-(KingdomGraphicAtlasData.ROWS/2)+selectedRow*snapshot.scale();
        return new int[]{x,z};
    }
    private void sendLandAction(int action){
        int[] chunk=selectedChunk();
        if(chunk==null)return;
        KingdomNetwork.CHANNEL.sendToServer(new ru.projectkingdom.network.AtlasLandActionPacket(
                action,chunk[0],chunk[1],LEASE_PRICES[leasePriceIndex]));
    }

    private void resetCenter() {
        if (minecraft == null || minecraft.player == null) return;
        followPlayer = true;
        centerX = minecraft.player.chunkPosition().x;
        centerZ = minecraft.player.chunkPosition().z;
        request();
    }
    private void setLayer(KingdomGraphicAtlasData.Layer chosen) {
        layer = chosen;
        request();
    }
    private void zoom(int delta) {
        scaleIndex = Math.max(0, Math.min(KingdomGraphicAtlasData.SCALES.length - 1, scaleIndex + delta));
        request();
    }
    private void pan(int dx, int dz) {
        followPlayer = false;
        int displacement = KingdomGraphicAtlasData.SCALES[scaleIndex] * 5;
        centerX = Math.max(-16384, Math.min(16384, centerX + dx * displacement));
        centerZ = Math.max(-16384, Math.min(16384, centerZ + dz * displacement));
        request();
    }
    private void request() {
        if (minecraft == null || minecraft.player == null) return;
        // Never display an old country's territory under newly panned coordinates.
        if (snapshot != null && (snapshot.centerX() != centerX || snapshot.centerZ() != centerZ
                || snapshot.scale() != KingdomGraphicAtlasData.SCALES[scaleIndex]
                || snapshot.layer() != layer)) {
            snapshot = null;
            selectedCol = -1;
            selectedRow = -1;
            selectedMarker = null;
            route = null;
            // Keep the chosen goal across automatic recentering while walking.
        }
        requestId++;
        KingdomNetwork.CHANNEL.sendToServer(new GraphicAtlasRequestPacket(
                requestId, centerX, centerZ,
                KingdomGraphicAtlasData.SCALES[scaleIndex], layer.ordinal()));
    }
    public void accept(KingdomGraphicAtlasData.Snapshot reply) {
        if (reply.requestId() != requestId || reply.centerX() != centerX
                || reply.centerZ() != centerZ
                || reply.scale() != KingdomGraphicAtlasData.SCALES[scaleIndex]
                || reply.layer() != layer) return;
        snapshot = reply;
        if (minecraft != null && minecraft.level != null) {
            selection.dimension(minecraft.level.dimension().location().toString());
            localSurface.refresh(minecraft.level,centerX,centerZ,reply.scale());
        }
        recomputeRoute();
    }
    @Override public void tick() {
        ticks++;
        if (minecraft != null && minecraft.player != null
                && (minecraft.player.chunkPosition().x != lastRouteChunkX
                    || minecraft.player.chunkPosition().z != lastRouteChunkZ)) {
            recomputeRoute();
        }
        if (ticks % 40 != 0) return;
        if (followPlayer && minecraft != null && minecraft.player != null) {
            int threshold = 3 * KingdomGraphicAtlasData.SCALES[scaleIndex];
            int playerX = minecraft.player.chunkPosition().x;
            int playerZ = minecraft.player.chunkPosition().z;
            if (Math.abs((long)playerX - centerX) > threshold
                    || Math.abs((long)playerZ - centerZ) > threshold) {
                centerX = playerX;
                centerZ = playerZ;
            }
        }
        request();
    }

    private void planSelectedRoute() {
        if (minecraft == null || minecraft.player == null || snapshot == null) return;
        if (selectedMarker != null) {
            destinationChunkX = Math.floorDiv(selectedMarker.blockX(),16);
            destinationChunkZ = Math.floorDiv(selectedMarker.blockZ(),16);
        } else if (selectedCol >= 0 && selectedRow >= 0) {
            int scale = KingdomGraphicAtlasData.SCALES[scaleIndex];
            destinationChunkX = centerX - (KingdomGraphicAtlasData.COLUMNS/2)*scale
                    + selectedCol*scale + scale/2;
            destinationChunkZ = centerZ - (KingdomGraphicAtlasData.ROWS/2)*scale
                    + selectedRow*scale + scale/2;
        } else return;
        recomputeRoute();
    }

    private void recomputeRoute() {
        if (minecraft == null || minecraft.player == null || snapshot == null
                || destinationChunkX == null || destinationChunkZ == null) return;
        lastRouteChunkX = minecraft.player.chunkPosition().x;
        lastRouteChunkZ = minecraft.player.chunkPosition().z;
        route = KingdomAtlasNavigator.plan(snapshot,lastRouteChunkX,lastRouteChunkZ,
                destinationChunkX,destinationChunkZ);
    }

    private String routeHint() {
        if(route==null)return "Выберите объект и нажмите Путь";
        return switch(route.status()) {
            case ROUTE -> "Пешком ≈ " + route.estimatedBlocks() + " блоков";
            case ALREADY_THERE -> "Вы у пункта назначения";
            case ZOOM_IN -> "Для пути: масштаб 1 чанк";
            case OUTSIDE_MAP -> "Цель вне видимой области";
            case UNCHARTED -> "Маршрут не исследован";
            case BLOCKED -> "Связного прохода нет";
        };
    }

    private void renderRoute(GuiGraphics gui) {
        if(route==null || route.status()!=KingdomAtlasNavigator.Status.ROUTE) return;
        var steps=route.steps();
        for(int i=1;i<steps.size();i++) {
            var p=steps.get(i-1);var q=steps.get(i);
            int ax=gridX+p.column()*cell+cell/2, ay=gridY+p.row()*cell+cell/2;
            int bx=gridX+q.column()*cell+cell/2, by=gridY+q.row()*cell+cell/2;
            int x1=Math.min(ax,bx),x2=Math.max(ax,bx);
            int y1=Math.min(ay,by),y2=Math.max(ay,by);
            gui.fill(x1-1,y1-1,x2+2,y2+2,0xFF253F67);
            gui.fill(x1,y1,x2+1,y2+1,0xFFFCE27B);
        }
    }

    private static int mix(int left, int right, int percentage) {
        int inv = 100 - percentage;
        int r = ((((left >> 16) & 255) * inv) + (((right >> 16) & 255) * percentage)) / 100;
        int g = ((((left >> 8) & 255) * inv) + (((right >> 8) & 255) * percentage)) / 100;
        int b = (((left & 255) * inv) + ((right & 255) * percentage)) / 100;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Terrain colors are read from real loaded TFC / Minecraft surface blocks. */
    private static int surfaceColor(KingdomGraphicAtlasData.Tile tile) {
        var types = KingdomAtlasTerrain.Type.values();
        int idx = tile.terrain();
        KingdomAtlasTerrain.Type type = idx >= 0 && idx < types.length
                ? types[idx] : KingdomAtlasTerrain.Type.UNKNOWN;
        int base = switch(type) {
            case UNKNOWN -> 0xFFE2D6B9;
            case PLAIN -> 0xFFC1CF96;
            case FOREST -> 0xFF719763;
            case WATER -> 0xFF82B5C2;
            case MOUNTAIN -> 0xFFA3A298;
            case ROAD -> 0xFFB39468;
        };
        // Simple hillshade: coarse elevation, not invented relief geometry.
        if (type == KingdomAtlasTerrain.Type.MOUNTAIN) {
            int shade = Math.max(0, Math.min(26, tile.elevation() / 5));
            return mix(base, 0xFF4E5048, shade);
        }
        return base;
    }

    private static int territoryColor(KingdomGraphicAtlasData.Tile tile,
                                      KingdomGraphicAtlasData.Layer layer) {
        int base = surfaceColor(tile);
        if (tile.planned() && layer == KingdomGraphicAtlasData.Layer.LAND)
            return mix(base, PLAN, 66);
        if (tile.claims() == 0) return base;
        if (tile.mixed()) return mix(base, 0xFFC08A6B, 70);
        if (layer == KingdomGraphicAtlasData.Layer.ENTERPRISES
                || layer == KingdomGraphicAtlasData.Layer.INFRASTRUCTURE)
            return mix(base, 0xFF9D9E88, 24);
        if (layer == KingdomGraphicAtlasData.Layer.LAND && tile.own()) return mix(base, OWN, 65);
        int seed = layer == KingdomGraphicAtlasData.Layer.POLITICAL
                    && !tile.nation().isEmpty() ? tile.nationColor() : tile.townColor();
        int paletteIndex = Math.floorMod(seed, TOWN_PALETTE.length);
        return mix(base, TOWN_PALETTE[paletteIndex], 66);
    }

    @Override public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        renderBackground(gui);
        KingdomAtlasSkin.frame(gui,left,top,panelWidth,panelHeight,navWidth,
                gridX+gridWidth+7,inspectorWidth>0?inspectorWidth-8:0);
        KingdomAtlasSkin.mapBezel(gui,gridX,gridY,gridWidth,gridHeight);
        gui.drawString(font,Component.literal(inspectorWidth>0
                    ? "PROJECT KINGDOM | УПРАВЛЕНИЕ ЗЕМЛЁЙ" : "KINGDOM"),
                gridX,top+8,INK,false);
        if (minecraft != null && minecraft.player != null) {
            gui.drawString(font, Component.literal("Вы: X " + minecraft.player.blockPosition().getX()
                    + "  Z " + minecraft.player.blockPosition().getZ()),
                    gridX, top + panelHeight - 17, INK, false);
        }
        // "1:1" looked like an unexplained map ratio. Our scale is
        // Minecraft chunks per map cell, not a paper-map distance scale.
        if(gridWidth>=235){
            String scaleText=KingdomGraphicAtlasData.SCALES[scaleIndex]+" чанк/клетка";
            gui.drawString(font,scaleText,gridX+gridWidth-font.width(scaleText)-3,
                    top+panelHeight-17,MUTED,false);
        }
        if (snapshot != null) {
            renderTiles(gui);
            renderSurveyedRoads(gui);
            renderBuildingOutlines(gui);
            renderRoute(gui);
            renderMapLegend(gui);
            renderInfrastructureMarkers(gui);
        } else gui.fill(gridX, gridY, gridX + gridWidth, gridY + gridHeight, FREE);
        // The position and heading of THIS player are rendered every frame,
        // independently of the slower terrain/territory snapshot refresh.
        renderPlayerMarker(gui);
        renderSelectionSummary(gui);

        renderKingdomInspector(gui);
        String mapHint=mapDrag && (Math.abs(dragEndX-dragStartX)>3
                || Math.abs(dragEndY-dragStartY)>3)
                ? "Отпустите мышь для перемещения"
                : selection.chunks().isEmpty() ? routeHint() : "Выбрано: "+selection.chunks().size()+" | R: аренда | G: сетка";
        gui.drawString(font,font.plainSubstrByWidth(mapHint,gridWidth - 4),
                gridX + 2,gridY + gridHeight + 8,INK,false);
        super.render(gui, mouseX, mouseY, partialTick);
        if (snapshot != null && mouseX >= gridX && mouseX < gridX + gridWidth
                && mouseY >= gridY && mouseY < gridY + gridHeight) {
            int col = (mouseX - gridX) / cell, row = (mouseY - gridY) / cell;
            var tile = snapshot.tile(col,row);
            int x = centerX - (KingdomGraphicAtlasData.COLUMNS / 2) * snapshot.scale()
                    + col * snapshot.scale();
            int z = centerZ - (KingdomGraphicAtlasData.ROWS / 2) * snapshot.scale()
                    + row * snapshot.scale();
            String terrain = switch (KingdomAtlasTerrain.Type.values()[tile.terrain()]) {
                case UNKNOWN -> "местность не загружена";
                case PLAIN -> "равнина";
                case FOREST -> "лес";
                case WATER -> "вода";
                case MOUNTAIN -> "горы";
                case ROAD -> "дорога";
            };
            var mark = infrastructureAt(mouseX, mouseY);
            if (mark != null) {
                gui.renderTooltip(font, Component.literal(
                        markerTypeName(mark.kind()) + ": " + mark.label()
                        + " | X " + mark.blockX() + " Z " + mark.blockZ()),
                        mouseX, mouseY);
            } else {
                gui.renderTooltip(font, Component.literal("Участок (чанк) " + x + ", " + z
                        + " | " + terrain + " | " + (tile.town().isEmpty() ? "нет данных о владении" : tile.town())
                        + " | " + tile.statusText()),
                        mouseX, mouseY);
            }
        }
    }

    /** Visible on EVERY GUI scale; never requires hovering over an unknown icon. */
    private void renderMapLegend(GuiGraphics gui) {
        int x=gridX+3,y=gridY+3;
        boolean narrow=gridWidth<178;
        int w=narrow?Math.min(gridWidth-6,111):171;
        gui.fill(x,y,x+w,y+(narrow?37:26),0xD92B241C);
        if(narrow){
            legendLabel(gui,x+4,y+4,0xFF19C9FF,"Вы");
            legendLabel(gui,x+47,y+4,0xFFF0C551,"Фирма");
            legendLabel(gui,x+4,y+15,0xFFCA7569,"Ратуша");
        }else{
            legendLabel(gui,x+4,y+4,0xFF19C9FF,"Вы");
            legendLabel(gui,x+46,y+4,0xFFF0C551,"Фирма");
            legendLabel(gui,x+105,y+4,0xFFCA7569,"Ратуша");
        }
        legendLabel(gui,x+4,y+(narrow?24:16),0xFFE0A93A,"Резерв");
        legendLabel(gui,x+63,y+(narrow?24:16),0xFF5FB8FF,"Аренда");
    }
    private void legendLabel(GuiGraphics gui,int x,int y,int color,String label){
        gui.fill(x,y+1,x+7,y+8,0xFF211B16);
        gui.fill(x+1,y+2,x+6,y+7,color);
        gui.drawString(font,label,x+10,y,0xFFFFEDCB,false);
    }

    /** A real selected name is shown even at compact scales with no inspector. */
    private void renderSelectionSummary(GuiGraphics gui){
        if(snapshot==null)return;
        String label;
        if(selectedMarker!=null) {
            label=markerTypeName(selectedMarker.kind())+": "+selectedMarker.label()
                    +"  |  X "+selectedMarker.blockX()+" Z "+selectedMarker.blockZ();
        } else if(selectedCol>=0 && selectedRow>=0){
            var tile=snapshot.tile(selectedCol,selectedRow);
            int x=centerX-(KingdomGraphicAtlasData.COLUMNS/2)*snapshot.scale()
                    +selectedCol*snapshot.scale();
            int z=centerZ-(KingdomGraphicAtlasData.ROWS/2)*snapshot.scale()
                    +selectedRow*snapshot.scale();
            label=(tile.town().isBlank()?"Владение не подтверждено":tile.town())
                    +"  |  чанк "+x+", "+z;
        } else return;
        int y=gridY+gridHeight-17;
        // The name of the settlement is never cut: the line of the summary
        // grows upwards when the name needs a second line.
        var lines=wrapText(label,gridWidth-13);
        int extra=Math.max(0,lines.size()-1)*10;
        gui.fill(gridX+2,y-extra,gridX+gridWidth-2,y+15,0xE7292119);
        gui.fill(gridX+2,y-extra,gridX+4,y+15,0xFFFFD581);
        for(int i=0;i<lines.size();i++)
            gui.drawString(font,lines.get(i),gridX+7,y+4-extra+i*10,0xFFFFE5BB,false);
    }

    /** Right information panel, shared by all map tabs (no separate chest menus). */
    private void renderKingdomInspector(GuiGraphics gui) {
        if (inspectorWidth <= 0) return; // map summary handles compact screens
        int x=gridX+gridWidth+7;
        int w=inspectorWidth-10;
        int bottom=top+panelHeight-48;
        gui.fill(x-3,top+27,x+w+3,bottom+2,0x28FFF0C8);
        gui.drawString(font,Component.literal("СВЕДЕНИЯ"),x,top+33,INK,false);
        gui.fill(x,top+46,x+w,top+47,0xFFA7906D);

        int y=top+53;
        int lines=0;
        if(selectedMarker != null) {
            lines=shortInfo(gui,selectedMarker.label(),x,y,w,INK);
            lines+=shortInfo(gui,markerTypeName(selectedMarker.kind()),x,y+lines*13,w,MUTED);
            lines+=shortInfo(gui,"X "+selectedMarker.blockX(),x,y+lines*13,w,MUTED);
            lines+=shortInfo(gui,"Z "+selectedMarker.blockZ(),x,y+lines*13,w,MUTED);
        } else if(snapshot != null && selectedCol >= 0 && selectedRow >= 0) {
            var tile=snapshot.tile(selectedCol,selectedRow);
            lines=shortInfo(gui,tile.town().isEmpty()?"Владение не подтверждено":tile.town(),x,y,w,INK);
            if(!tile.nation().isEmpty())
                lines+=shortInfo(gui,tile.nation(),x,y+lines*13,w,MUTED);
            String terrain=switch(KingdomAtlasTerrain.Type.values()[tile.terrain()]){
                case UNKNOWN -> "Не исследовано";
                case PLAIN -> "Равнина";
                case FOREST -> "Лес";
                case WATER -> "Вода";
                case MOUNTAIN -> "Горы";
                case ROAD -> "Дорога";
            };
            lines+=shortInfo(gui,terrain,x,y+lines*13,w,MUTED);
            if(tile.enterprises()>0)
                lines+=shortInfo(gui,"Предприятий: "+tile.enterprises(),x,y+lines*13,w,INK);
            lines+=shortInfo(gui,"Статус: "+tile.statusText(),x,y+lines*13,w,INK);
            int chunkX=centerX-(KingdomGraphicAtlasData.COLUMNS/2)+selectedCol*snapshot.scale();
            int chunkZ=centerZ-(KingdomGraphicAtlasData.ROWS/2)+selectedRow*snapshot.scale();
            lines+=shortInfo(gui,"Границы: "+(chunkX<<4)+"…"+((chunkX<<4)+15)+" / "+(chunkZ<<4)+"…"+((chunkZ<<4)+15),x,y+lines*13,w,MUTED);
        } else {
            lines=shortInfo(gui,"Выберите область",x,y,w,MUTED);
            lines+=shortInfo(gui,"или здание",x,y+lines*13,w,MUTED);
        }

        int legendY=Math.min(bottom-46,top+127);
        if (legendY > y+lines*13+8) {
            gui.drawString(font,Component.literal("УСЛОВНЫЕ ЗНАКИ"),x,legendY,INK,false);
            legendItem(gui,x,legendY+12,OWN,"Своя земля",w);
            legendItem(gui,x,legendY+24,0xFFC18D55,"Чужая земля",w);
            legendItem(gui,x,legendY+36,PLAN,"План расширения",w);
        }
    }

    /**
     * A line of the panel without a cut name.
     *
     * <p>A Russian name of a settlement, of a nation or of a building is never
     * cut: the text is broken into whole words and every line is written in
     * full. The method returns the number of the drawn lines.
     */
    private int shortInfo(GuiGraphics gui,String value,int x,int y,int maxWidth,int color){
        var lines=wrapText(value,Math.max(12,maxWidth));
        for(int i=0;i<lines.size();i++)
            gui.drawString(font,lines.get(i),x,y+i*10,color,false);
        return lines.size();
    }

    /** The lines of a text that fit into the width, broken by whole words. */
    private java.util.List<String> wrapText(String value,int maxWidth){
        java.util.List<String> lines=new java.util.ArrayList<>();
        if(value==null||value.isEmpty())return lines;
        int width=Math.max(12,maxWidth);
        StringBuilder line=new StringBuilder();
        for(String word:value.split(" ")){
            if(line.length()>0&&font.width(line.toString()+" "+word)>width){
                lines.add(line.toString());line.setLength(0);
            }
            if(line.length()>0)line.append(' ');
            line.append(word);
        }
        if(line.length()>0)lines.add(line.toString());
        for(int i=0;i<lines.size();i++)
            if(font.width(lines.get(i))>width)
                lines.set(i,font.plainSubstrByWidth(lines.get(i),width)+"…");
        return lines;
    }
    private void legendItem(GuiGraphics gui,int x,int y,int color,String name,int w){
        gui.fill(x,y,x+7,y+7,color);
        shortInfo(gui,name,x+10,y,w-10,MUTED);
    }
    private static String markerTypeName(KingdomAtlasInfrastructure.Kind kind){
        return switch(kind){
            case BUILDING -> "Здание";
            case TOWN_HALL -> "Ратуша";
            case ADMINISTRATION -> "Администрация";
            case ENTERPRISE -> "Предприятие";
            case ROAD -> "Дорога";
            case BRIDGE -> "Мост";
        };
    }

    /** Each marker has real world coordinates provided by server registries. */
    private int markerScreenX(KingdomAtlasInfrastructure.Marker marker) {
        long westChunk = (long)centerX - (KingdomGraphicAtlasData.COLUMNS / 2L)
                * KingdomGraphicAtlasData.SCALES[scaleIndex];
        double offset = (marker.blockX() / 16.0 - westChunk)
                / KingdomGraphicAtlasData.SCALES[scaleIndex];
        return gridX + (int)Math.round(offset * cell);
    }

    private int markerScreenY(KingdomAtlasInfrastructure.Marker marker) {
        long northChunk = (long)centerZ - (KingdomGraphicAtlasData.ROWS / 2L)
                * KingdomGraphicAtlasData.SCALES[scaleIndex];
        double offset = (marker.blockZ() / 16.0 - northChunk)
                / KingdomGraphicAtlasData.SCALES[scaleIndex];
        return gridY + (int)Math.round(offset * cell);
    }

    private boolean markerVisible(KingdomAtlasInfrastructure.Marker marker) {
        if (layer == KingdomGraphicAtlasData.Layer.POLITICAL)
            return marker.kind() == KingdomAtlasInfrastructure.Kind.TOWN_HALL
                    || marker.kind() == KingdomAtlasInfrastructure.Kind.ADMINISTRATION;
        if (layer == KingdomGraphicAtlasData.Layer.ENTERPRISES)
            return marker.kind() == KingdomAtlasInfrastructure.Kind.ENTERPRISE;
        return true;
    }

    private int markerColor(KingdomAtlasInfrastructure.Marker marker) {
        return switch (marker.kind()) {
            case TOWN_HALL -> 0xFFCE8176;
            case ADMINISTRATION -> 0xFF67D6D6;
            case ENTERPRISE -> 0xFFFAD447;
            case BUILDING -> 0xFFF2F2ED;
            case ROAD -> 0xFF9F6941;
            case BRIDGE -> 0xFFB5D6E1;
        };
    }

    /** Draw a coarse road network from genuinely surveyed dirt_path cells. */
    private void renderSurveyedRoads(GuiGraphics gui) {
        if (snapshot == null) return;
        int road = KingdomAtlasTerrain.Type.ROAD.ordinal();
        int paint = 0xFF9A673B, highlight = 0xFFEAC690;
        for (int row = 0; row < KingdomGraphicAtlasData.ROWS; row++) {
            for (int col = 0; col < KingdomGraphicAtlasData.COLUMNS; col++) {
                if (snapshot.tile(col,row).terrain() != road) continue;
                int px = gridX + col * cell + cell / 2;
                int py = gridY + row * cell + cell / 2;
                gui.fill(px - 2,py - 2,px + 3,py + 3,paint);
                gui.fill(px - 1,py - 1,px + 2,py + 2,highlight);
                if (col + 1 < KingdomGraphicAtlasData.COLUMNS
                        && snapshot.tile(col+1,row).terrain() == road) {
                    gui.fill(px,py-2,px+cell+1,py+3,paint);
                    gui.fill(px,py-1,px+cell+1,py+2,highlight);
                }
                if (row + 1 < KingdomGraphicAtlasData.ROWS
                        && snapshot.tile(col,row+1).terrain() == road) {
                    gui.fill(px-2,py-2,px+3,py+cell+1,paint);
                    gui.fill(px-1,py-1,px+2,py+cell+1,highlight);
                }
            }
        }
    }

    private void renderBuildingOutlines(GuiGraphics gui) {
        if(snapshot==null) return;
        int scale=KingdomGraphicAtlasData.SCALES[scaleIndex];
        long west=((long)centerX-(KingdomGraphicAtlasData.COLUMNS/2L)*scale)*16L;
        long north=((long)centerZ-(KingdomGraphicAtlasData.ROWS/2L)*scale)*16L;
        for(var outline:snapshot.outlines()) {
            int x1=gridX+(int)Math.floor(((long)outline.minX()-west)*cell/(16.0*scale));
            int z1=gridY+(int)Math.floor(((long)outline.minZ()-north)*cell/(16.0*scale));
            int x2=gridX+(int)Math.ceil(((long)outline.maxX()+1-west)*cell/(16.0*scale));
            int z2=gridY+(int)Math.ceil(((long)outline.maxZ()+1-north)*cell/(16.0*scale));
            if(x2<=gridX||z2<=gridY||x1>=gridX+gridWidth||z1>=gridY+gridHeight)continue;
            x1=Math.max(gridX,x1);z1=Math.max(gridY,z1);
            x2=Math.min(gridX+gridWidth,x2);z2=Math.min(gridY+gridHeight,z2);
            if(x2<=x1||z2<=z1)continue;
            int stroke=switch(outline.kind()) {
                case ROAD -> 0xFF8C5B35;
                case BRIDGE -> 0xFFDEF1ED;
                case TOWN_HALL -> 0xFFFFDC75;
                case BUILDING, ADMINISTRATION, ENTERPRISE -> 0xFFEFE2BF;
            };
            gui.fill(x1,z1,x2,z1+1,stroke);
            gui.fill(x1,z2-1,x2,z2,stroke);
            gui.fill(x1,z1,x1+1,z2,stroke);
            gui.fill(x2-1,z1,x2,z2,stroke);
        }
    }

    /** A visible letter identifies the type without relying on color alone. */
    private static String markerSymbol(KingdomAtlasInfrastructure.Kind kind) {
        return switch(kind){
            case TOWN_HALL -> "Р";
            case ADMINISTRATION -> "А";
            case ENTERPRISE -> "Ф";
            case BUILDING -> "З";
            case ROAD -> "Д";
            case BRIDGE -> "М";
        };
    }
    private void renderInfrastructureMarkers(GuiGraphics gui) {
        if(snapshot==null)return;
        java.util.List<int[]> captions=new java.util.ArrayList<>();
        for(var mark:snapshot.markers()){
            if(!markerVisible(mark))continue;
            int px=markerScreenX(mark),py=markerScreenY(mark);
            if(px<gridX+6||py<gridY+6
                    ||px>=gridX+gridWidth-6||py>=gridY+gridHeight-6)continue;
            boolean chosen=mark.equals(selectedMarker);
            int dark=0xFF241B15,tint=markerColor(mark);
            gui.fill(px-5,py-5,px+6,py+6,dark);
            gui.fill(px-4,py-4,px+5,py+5,tint);
            gui.drawCenteredString(font,markerSymbol(mark.kind()),px,py-4,dark);
            if(chosen){
                gui.fill(px-6,py-6,px+7,py-5,0xFFFFFFFF);
                gui.fill(px-6,py+6,px+7,py+7,0xFFFFFFFF);
                gui.fill(px-6,py-6,px-5,py+7,0xFFFFFFFF);
                gui.fill(px+6,py-6,px+7,py+7,0xFFFFFFFF);
            }
            if(layer!=KingdomGraphicAtlasData.Layer.ENTERPRISES
                    ||mark.kind()!=KingdomAtlasInfrastructure.Kind.ENTERPRISE
                    ||captions.size()>=6||cell<8)continue;
            String name=font.plainSubstrByWidth(mark.label(),Math.min(104,gridWidth-32));
            int w=font.width(name)+9;
            int lx=px+9,ly=py-7;
            if(lx+w>gridX+gridWidth-3)lx=px-w-9;
            if(lx<gridX+3||ly<gridY+19||ly+14>gridY+gridHeight-19)continue;
            boolean clash=false;
            for(int[] box:captions)
                if(lx<box[2]+3&&lx+w+3>box[0]
                        &&ly<box[3]+3&&ly+17>box[1])clash=true;
            if(clash)continue;
            gui.fill(lx,ly,lx+w,ly+14,0xEC302319);
            gui.fill(lx,ly,lx+2,ly+14,tint);
            gui.drawString(font,name,lx+5,ly+3,0xFFFFEACC,false);
            captions.add(new int[]{lx,ly,lx+w,ly+14});
        }
    }

    private KingdomAtlasInfrastructure.Marker infrastructureAt(double mouseX, double mouseY) {
        if (snapshot == null) return null;
        KingdomAtlasInfrastructure.Marker closest = null;
        double bestDistance = 36;
        for (var mark : snapshot.markers()) {
            if (!markerVisible(mark)) continue;
            int px = markerScreenX(mark), py = markerScreenY(mark);
            if (px < gridX + 3 || py < gridY + 3
                    || px >= gridX + gridWidth - 3 || py >= gridY + gridHeight - 3) continue;
            double dx = mouseX - px, dy = mouseY - py;
            double d = dx * dx + dy * dy;
            if (d < bestDistance) { bestDistance = d; closest = mark; }
        }
        return closest;
    }

    private void renderPlayerMarker(GuiGraphics gui) {
        if (minecraft == null || minecraft.player == null) return;
        var player = minecraft.player;
        var projection = KingdomAtlasPlayerMarker.project(
                player.getX(), player.getZ(), player.getYRot(), centerX, centerZ,
                KingdomGraphicAtlasData.SCALES[scaleIndex]);
        int x = gridX + (int)Math.round(projection.gridX() * cell);
        int y = gridY + (int)Math.round(projection.gridY() * cell);
        if (!projection.onMap()) {
            // A marker pinned to the rim signifies DIRECTION, not a false
            // world position. The actual X/Z coordinates remain in the footer.
            x = Math.max(gridX + 4, Math.min(gridX + gridWidth - 5, x));
            y = Math.max(gridY + 4, Math.min(gridY + gridHeight - 5, y));
        }
        // The cyan player position is drawn AFTER businesses and town halls.
        // Its solid in-map caption stays readable beside nearby company pins.
        int dark=0xFF1D2733,white=0xFFFFFFFF;
        int cyan=projection.onMap()?0xFF17C7ED:0xFFFFC24D;
        gui.fill(x-6,y-6,x+7,y+7,dark);
        gui.fill(x-5,y-5,x+6,y+6,white);
        gui.fill(x-4,y-4,x+5,y+5,cyan);
        gui.fill(x-2,y-2,x+3,y+3,0xFF16465F);
        for(int step=4;step<=9;step++){
            int dx=(int)Math.round(projection.facingX()*step);
            int dy=(int)Math.round(projection.facingY()*step);
            gui.fill(x+dx-1,y+dy-1,x+dx+2,y+dy+2,dark);
            gui.fill(x+dx,y+dy,x+dx+1,y+dy+1,cyan);
        }
        String caption=projection.onMap()?"ВЫ":"ВНЕ КАРТЫ";
        int w=font.width(caption)+10;
        int tx=x+12;
        if(tx+w>=gridX+gridWidth)tx=x-w-12;
        tx=Math.max(gridX+1,Math.min(gridX+gridWidth-w-1,tx));
        int ty=Math.max(gridY+16,Math.min(gridY+gridHeight-19,y-6));
        gui.fill(tx,ty,tx+w,ty+14,0xEF182E3C);
        gui.fill(tx,ty,tx+2,ty+14,cyan);
        gui.drawString(font,caption,tx+5,ty+3,white,false);
    }

    private void shortText(GuiGraphics gui, String text, int x, int y) {
        // The name is cut by its real width, not by the number of letters.
        gui.drawString(font, Component.literal(font.plainSubstrByWidth(text, gridWidth - 13)),
                x, y, INK, false);
    }

    private void renderTiles(GuiGraphics gui) {
        for (int row = 0; row < KingdomGraphicAtlasData.ROWS; row++) {
            for (int col = 0; col < KingdomGraphicAtlasData.COLUMNS; col++) {
                var tile = snapshot.tile(col,row);
                int x = gridX + col * cell, y = gridY + row * cell;
                int fill = territoryColor(tile, layer);
                gui.fill(x, y, x + cell, y + cell, fill);
                int worldX=centerX-KingdomGraphicAtlasData.COLUMNS/2+col;
                int worldZ=centerZ-KingdomGraphicAtlasData.ROWS/2+row;
                if(snapshot.scale()==1){
                    int[] surface=localSurface.at(worldX,worldZ);
                    if(surface!=null && cell>=4){
                        for(int dz=0;dz<4;dz++) for(int dx=0;dx<4;dx++){
                            int rgb=surface[dz*4+dx];
                            if(rgb==0) continue;
                            int color=tile.claims()>0||tile.planned()?mix(rgb,fill,48):rgb;
                            gui.fill(x+dx*cell/4,y+dz*cell/4,x+(dx+1)*cell/4,y+(dz+1)*cell/4,color);
                        }
                    }
                    if(grid){
                        gui.fill(x,y,x+1,y+cell,0x50392B1E);
                        gui.fill(x,y,x+cell,y+1,0x50392B1E);
                    }
                }
                // Thick high-contrast OUTER city edges, including right/bottom
                // borders. Adjacent chunks of the same town have no internal seams.
                if(tile.claims()>0){
                    int border=tile.own()?0xFF39E76B:0xFFEC5950;
                    int thick=cell>=7?2:1;
                    if(col==0||different(tile,snapshot.tile(col-1,row)))
                        gui.fill(x,y,x+thick,y+cell,border);
                    if(row==0||different(tile,snapshot.tile(col,row-1)))
                        gui.fill(x,y,x+cell,y+thick,border);
                    if(col==KingdomGraphicAtlasData.COLUMNS-1||different(tile,snapshot.tile(col+1,row)))
                        gui.fill(x+cell-thick,y,x+cell,y+cell,border);
                    if(row==KingdomGraphicAtlasData.ROWS-1||different(tile,snapshot.tile(col,row+1)))
                        gui.fill(x,y+cell-thick,x+cell,y+cell,border);
                }
                // Real land status of the registries: purchase reservation and lease.
                // Corner ticks keep the terrain readable under the marker.
                if(tile.reserved()||tile.leased()){
                    int reservedMark=0xFFE0A93A,leasedMark=0xFF5FB8FF;
                    int inset=cell>=7?1:0;
                    int size=cell>=7?3:2;
                    if(tile.reserved()){
                        gui.fill(x+inset,y+inset,x+inset+size,y+inset+size,reservedMark);
                        gui.fill(x+cell-inset-size,y+cell-inset-size,x+cell-inset,y+cell-inset,reservedMark);
                    }
                    if(tile.leased()){
                        gui.fill(x+cell-inset-size,y+inset,x+cell-inset,y+inset+size,leasedMark);
                        gui.fill(x+inset,y+cell-inset-size,x+inset+size,y+cell-inset,leasedMark);
                    }
                }
                // Enterprise markers use their real server-reported coordinates.
                // The generic yellow square per tile was a misleading duplicate.
                if ((selectedCol == col && selectedRow == row) || (snapshot.scale()==1 && selection.contains(worldX,worldZ))) {
                    gui.fill(x, y, x + cell, y + 1, 0xFFFFFFFF);
                    gui.fill(x, y + cell - 1, x + cell, y + cell, 0xFFFFFFFF);
                    gui.fill(x, y, x + 1, y + cell, 0xFFFFFFFF);
                    gui.fill(x + cell - 1, y, x + cell, y + cell, 0xFFFFFFFF);
                }
            }
        }
        // City names belong to the political view. Leaving them off the
        // navigation/business layers prevents nameplates covering the player.
        if(layer!=KingdomGraphicAtlasData.Layer.POLITICAL)return;
        // Render a few readable settlement captions at their visible centroids.
        // Never fabricate villages for empty cells or reveal hidden ore.
        java.util.Map<String, int[]> captions = new java.util.LinkedHashMap<>();
        for (int row = 0; row < KingdomGraphicAtlasData.ROWS; row++) {
            for (int col = 0; col < KingdomGraphicAtlasData.COLUMNS; col++) {
                var tile = snapshot.tile(col,row);
                if (tile.claims() == 0 || tile.town().isBlank()
                        || "Несколько городов".equals(tile.town())) continue;
                String name = layer == KingdomGraphicAtlasData.Layer.POLITICAL
                        && !tile.nation().isBlank() ? tile.nation() : tile.town();
                int[] current = captions.computeIfAbsent(name, unused -> new int[3]);
                current[0] += col; current[1] += row; current[2]++;
            }
        }
        int shown = 0;
        java.util.List<int[]> drawn = new java.util.ArrayList<>();
        for (var caption : captions.entrySet()) {
            int[] area = caption.getValue();
            if (area[2] < 2 || shown >= 5) continue;
            int px = gridX + (area[0] * cell / area[2]) + cell / 2;
            int py = gridY + (area[1] * cell / area[2]) + cell / 2;
            boolean overlap = false;
            for (int[] old : drawn)
                if (Math.abs(px - old[0]) < 80 && Math.abs(py - old[1]) < 16) overlap = true;
            if (overlap) continue;
            String name = font.plainSubstrByWidth(caption.getKey(), gridWidth - 13);
            int w = Math.min(gridWidth - 4, font.width(name) + 9);
            px = Math.max(gridX + w / 2 + 2, Math.min(gridX + gridWidth - w / 2 - 2, px));
            gui.fill(px - w / 2, py - 5, px + w / 2, py + 7, 0xD334281F);
            gui.drawCenteredString(font, name, px, py - 3, 0xFFFBEBD0);
            drawn.add(new int[]{px,py}); shown++;
        }
    }
    private boolean different(KingdomGraphicAtlasData.Tile a, KingdomGraphicAtlasData.Tile b) {
        if (a.claims() == 0 && b.claims() == 0) return false;
        if (a.claims() == 0 || b.claims() == 0) return true;
        // City limits stay visible even for two cities in the same nation.
        return a.townColor()!=b.townColor() || a.mixed() || b.mixed();
    }
    private boolean insideMap(double x,double y){
        return x>=gridX && x<gridX+gridWidth && y>=gridY && y<gridY+gridHeight;
    }

    @Override public boolean mouseClicked(double mx,double my,int button){
        if (insideMap(mx,my) && button==1) {
            // Secondary click clears a destination without altering the land.
            destinationChunkX=destinationChunkZ=null;
            route=null;
            return true;
        }
        if (insideMap(mx,my) && button==0) {
            if(snapshot!=null && hasShiftDown()){
                selectedMarker=null;
                selectedCol=((int)mx-gridX)/cell;
                selectedRow=((int)my-gridY)/cell;
                selection.click(centerX,centerZ,snapshot.scale(),selectedCol,selectedRow,true);
                return true;
            }
            mapDrag=true;
            dragStartX=dragEndX=mx;
            dragStartY=dragEndY=my;
            selectedMarker=infrastructureAt(mx,my);
            destinationChunkX=destinationChunkZ=null;
            route=null;
            selectedCol=((int)mx-gridX)/cell;
            selectedRow=((int)my-gridY)/cell;
            return true;
        }
        return super.mouseClicked(mx,my,button);
    }

    @Override public boolean mouseDragged(double mx,double my,int button,double dx,double dy){
        if(mapDrag && button==0){
            dragEndX=mx;dragEndY=my;
            return true;
        }
        return super.mouseDragged(mx,my,button,dx,dy);
    }

    @Override public boolean mouseReleased(double mx,double my,int button){
        if(mapDrag && button==0){
            mapDrag=false;
            int dx=(int)Math.round((dragStartX-mx)/cell);
            int dz=(int)Math.round((dragStartY-my)/cell);
            if(Math.abs(mx-dragStartX)>=cell/2.0||Math.abs(my-dragStartY)>=cell/2.0){
                int scale=KingdomGraphicAtlasData.SCALES[scaleIndex];
                centerX=Math.max(-16384,Math.min(16384,centerX+dx*scale));
                centerZ=Math.max(-16384,Math.min(16384,centerZ+dz*scale));
                followPlayer=false;
                request();
            } else if(snapshot!=null && selectedMarker==null) {
                selection.click(centerX,centerZ,snapshot.scale(),selectedCol,selectedRow,false);
            }
            return true;
        }
        return super.mouseReleased(mx,my,button);
    }

    @Override public boolean mouseScrolled(double mx,double my,double delta){
        if(delta!=0)zoom(delta>0?-1:1);
        return true;
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers){
        // Pan/zoom shortcuts precede vanilla focus navigation; Tab and
        // Enter still work on our normal accessible Minecraft buttons.
        switch(key){
            case GLFW.GLFW_KEY_LEFT -> pan(-1,0);
            case GLFW.GLFW_KEY_RIGHT -> pan(1,0);
            case GLFW.GLFW_KEY_UP -> pan(0,-1);
            case GLFW.GLFW_KEY_DOWN -> pan(0,1);
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> zoom(-1);
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> zoom(1);
            case GLFW.GLFW_KEY_HOME -> resetCenter();
            case GLFW.GLFW_KEY_G -> grid=!grid;
            case GLFW.GLFW_KEY_BACKSPACE -> selection.clear();
            case GLFW.GLFW_KEY_R -> { if(minecraft!=null && !selection.chunks().isEmpty()) minecraft.setScreen(new KingdomLandSelectionScreen(this,selection.chunks())); }
            default -> {return super.keyPressed(key,scan,modifiers);}
        }
        return true;
    }
    @Override public boolean isPauseScreen() { return false; }
}
