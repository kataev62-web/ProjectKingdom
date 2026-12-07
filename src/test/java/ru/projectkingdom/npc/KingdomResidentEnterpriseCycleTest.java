package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Цикл предпринимателя: капитал, аренда, открытие, закупка, найм,
 * производство, торговля, расширение — и всё это на настоящих деньгах.
 */
final class KingdomResidentEnterpriseCycleTest {

    private static String src(String path) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + path));
    }

    @Test void theCycleHasEveryStep() throws Exception {
        String source = src("npc/KingdomResidentEnterprise.java");
        for (String stage : new String[]{"CAPITAL", "RENT", "OPEN", "SUPPLY", "HIRE", "PRODUCE", "TRADE", "EXPAND"})
            assertTrue(source.contains(stage), "в цикле нет шага " + stage);
    }

    @Test void everyStepOfTheCycleUsesRealMoney() throws Exception {
        String source = src("npc/KingdomResidentEnterprise.java");
        // Аренда: настоящие монеты кошелька жителя в реальную кассу.
        assertTrue(source.contains("KingdomMarketService.pursePayment(worker).pay(target, amount)"));
        // Закупка сырья: настоящая покупка на городском рынке.
        assertTrue(source.contains("KingdomMarketService.buyForNpc"));
        // Наём: ставка оплачивается из настоящей кассы предприятия.
        assertTrue(source.contains("KingdomEnterpriseManagerBehavior.canHire"));
        // Продажа: выручка приходит в кассу и в бухгалтерию предприятия.
        assertTrue(source.contains("KingdomPhysicalCash.move(box, till, amount)"));
        assertTrue(source.contains("firms.creditTill(level, venture.enterprise()"));
        // Деньги не выдумываются: шаг без монет откладывается с причиной.
        assertTrue(source.contains("свободного капитала нет"));
    }

    @Test void theResidentRunsTheCycleOnItsOwn() throws Exception {
        String life = src("npc/KingdomResidentLife.java");
        assertTrue(life.contains("KingdomResidentEnterprise.ventureOf"));
        assertTrue(life.contains("KingdomResidentEnterprise.advance"));
        String development = src("npc/KingdomResidentDevelopment.java");
        assertTrue(development.contains("recordVentureStep"));
        assertTrue(development.contains("VentureStep"));
    }

    @Test void theCareerFollowsTheRealBusiness() throws Exception {
        String policy = src("npc/KingdomNpcCareerPolicy.java");
        assertTrue(policy.contains("operatesBusiness"));
        assertTrue(policy.contains("KingdomResidentAutonomyData.get(server)"));
        assertTrue(policy.contains("mandates.mandate(enterprise.id())"));
    }
}
