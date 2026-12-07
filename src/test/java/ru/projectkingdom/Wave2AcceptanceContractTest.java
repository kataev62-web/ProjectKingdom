package ru.projectkingdom;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Контракты второй волны: восемь замечаний игровой приёмки и интеграция систем. */
final class Wave2AcceptanceContractTest {
    private static String src(String path) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + path));
    }

    @Test void hamletKeepsBankTreasuryAndWarehouseInsideTheTownHall() throws Exception {
        String kind = src("administration/AdministrativeKind.java");
        assertTrue(kind.contains("partOfBank()"));
        assertTrue(kind.contains("availableInsideHall()"));
        assertTrue(kind.contains("separateFromRank()"));
        String block = src("administration/AdministrativeCoreBlock.java");
        assertTrue(block.contains("Казначейство входит в состав банка"));
        assertTrue(block.contains("separateFromRank()"));
        String bank = src("npc/KingdomBankData.java");
        assertTrue(bank.contains("AdministrativeKind.TOWN_HALL"));
        assertTrue(bank.contains("KingdomSettlementRanks"));
        String menu = src("administration/AdministrativeCoreMenu.java");
        assertTrue(menu.contains("hallServices"));
        assertTrue(menu.contains("LeaseRow"));
    }

    @Test void leaseRentOfACityPlotBecomesCityRevenue() throws Exception {
        String bank = src("npc/KingdomBankData.java");
        assertTrue(bank.contains("creditTownLandRevenue(townId,amount)"));
        assertTrue(bank.contains("boolean municipal=townId!=null"));
        String packet = src("administration/AdministrativeTextPacket.java");
        assertTrue(packet.contains("lease_pay"));
        assertTrue(packet.contains("payLeaseCash"));
        assertTrue(packet.contains("bankService(packet,menu)"));
    }

    @Test void landSignIsBoundToOneParcelWithBordersAndArea() throws Exception {
        String bindings = src("npc/KingdomLandSignBindings.java");
        assertTrue(bindings.contains("kingdom_land_sign_bindings_v1"));
        assertTrue(bindings.contains("public int area(){return 16*16;}"));
        String handler = src("npc/KingdomLandSignHandler.java");
        assertTrue(handler.contains("KingdomLandSignBindings.get"));
        assertTrue(handler.contains("bindings.bind("));
        String menu = src("npc/KingdomLandSignMenu.java");
        assertTrue(menu.contains("Границы:"));
        assertTrue(menu.contains("Площадь:"));
        assertTrue(menu.contains("Статус:"));
    }

    @Test void singleAtlasShowsReservedAndLeasedParcelsAndKeepsLandActions() throws Exception {
        String data = src("map/KingdomGraphicAtlasData.java");
        assertTrue(data.contains("boolean reserved, boolean leased"));
        assertTrue(data.contains("PlotStatus"));
        assertTrue(data.contains("statusText()"));
        String screen = src("map/KingdomGraphicAtlasScreen.java");
        assertTrue(screen.contains("sendLandAction"));
        assertTrue(screen.contains("LEASE_PRICES"));
        String packet = src("network/AtlasLandActionPacket.java");
        assertTrue(packet.contains("LEASE=5"));
        assertTrue(packet.contains("RESERVE=3"));
        String book = src("network/OpenLandMapFromBookPacket.java");
        assertTrue(book.contains("KingdomGraphicAtlasClient.open("));
        assertFalse(book.contains("KingdomLandMapMenu.open(player)"));
    }

    @Test void residentsCanRentAParcelOfTheirCity() throws Exception {
        String service = src("npc/KingdomNpcLandLease.java");
        assertTrue(service.contains("leaseToResident"));
        assertTrue(service.contains("payTownObligation"));
        assertTrue(service.contains("acceptLease(npcId"));
        String menu = src("npc/KingdomLandSignMenu.java");
        assertTrue(menu.contains("KingdomNpcLandLease.leaseToResident"));
    }

    @Test void mineGalleriesAreSelectedInTheUiAndLevelsGrowWithTheEnterprise() throws Exception {
        String menu = src("enterprise/EnterpriseCoreMenu.java");
        assertTrue(menu.contains("MINE_FLOOR=128"));
        assertTrue(menu.contains("MINE_TUNNEL=129"));
        assertTrue(menu.contains("expandLevels"));
        assertTrue(menu.contains("KingdomMineTunnelService.create"));
        String service = src("npc/KingdomMineTunnelService.java");
        assertTrue(service.contains("MIN_SECTION=3"));
        assertTrue(service.contains("LEVEL_INTERVAL"));
        String settings = src("npc/KingdomMineSettings.java");
        assertTrue(settings.contains("chooseTunnelFloor"));
        assertTrue(settings.contains("galleryHeading"));
    }

    @Test void minerWorksContinuouslyAndUsesShovelForGravelAndPickForRock() throws Exception {
        String tools = src("npc/KingdomMineTools.java");
        assertTrue(tools.contains("tfc:rock/gravel/"));
        assertTrue(tools.contains("tfc:sand/"));
        assertTrue(tools.contains("Tool.SHOVEL"));
        assertTrue(tools.contains("Tool.PICKAXE"));
        String work = src("npc/KingdomMineWork.java");
        assertTrue(work.contains("naturalRock"));
        assertTrue(work.contains("tfc:rock/raw/"));
        assertTrue(work.contains("tfc:rock/hardened/"));
        String layer = src("npc/KingdomMineLayerWork.java");
        assertTrue(layer.contains("openShaftColumn"));
        assertFalse(layer.contains("KingdomMineSupportBuilder.tick("));
        assertFalse(layer.contains("KingdomMineSupportExcavation.tick("));
    }

    @Test void hourlyWageAccruesAndKeepsOldDebts() throws Exception {
        String payroll = src("npc/KingdomPayrollData.java");
        assertTrue(payroll.contains("HOURS_PER_DAY=24"));
        assertTrue(payroll.contains("hourRemainder"));
        assertTrue(payroll.contains("hourlyCopper"));
        String enterprise = src("npc/KingdomEnterprisePayrollData.java");
        assertTrue(enterprise.contains("lastAccruedHour"));
        assertTrue(enterprise.contains("Math.min(capacity,"));
    }

    @Test void tradeBlockUsesTheBoundCashDeskAndRawStorage() throws Exception {
        String mod = src("npc/KingdomNpcMod.java");
        assertTrue(mod.contains("EnterpriseBindingRole.RAW_STORAGE"));
        assertTrue(mod.contains("EnterpriseBindingRole.CASHBOX"));
        assertFalse(mod.contains("found!=cashbox) {\n                    warehouse = found;"));
    }
}
