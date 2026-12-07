package ru.projectkingdom.settlement;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.state.KingdomSettlementDirectory;

/**
 * Единая система поселений: дубль чужой деревни против города Kingdom.
 *
 * <p>Поселение MCA, Living Villages или Townstead, которое стоит на земле
 * города Kingdom, больше не считается вторым поселением: оно становится
 * синонимом легального поселения города. Сводка населения, зданий и
 * территории читается один раз, в городе.
 *
 * <p>Слияние ничего не удаляет и ничего не переносит: запись о дублике
 * остаётся в реестре, семьи, предприятия и права собственности остаются у
 * своих владельцев, а деньги не двигаются вообще. Слияние идемпотентно:
 * повторный запуск не меняет реестр.
 */
public final class KingdomSettlementUnifier {
    private KingdomSettlementUnifier() {}

    /** Что сделал один запуск слияния. */
    public record Report(int checked, int merged, int linked) {
        public static Report empty() { return new Report(0, 0, 0); }
    }

    /**
     * Сливает дубли внешних поселений с легальным поселением их города.
     *
     * <p>Дублем считается внешнее поселение, привязанное к тому же городу,
     * у которого уже есть своё легальное поселение Project Kingdom.
     *
     * @param directory единый реестр поселений
     * @return что изменилось в реестре
     */
    public static Report unify(KingdomSettlementDirectory directory) {
        if (directory == null) return Report.empty();
        int checked = 0, merged = 0, linked = 0;
        for (var entry : directory.entries()) {
            if (entry.source() == KingdomSettlementDirectory.Source.KINGDOM) continue;
            if (entry.townId() == null) continue;
            var legal = directory.entry(entry.townId());
            if (legal == null || legal.source() != KingdomSettlementDirectory.Source.KINGDOM) continue;
            if (legal.id().equals(entry.id())) continue;
            checked++;
            // Дубль помечается, но не удаляется: его история остаётся в реестре.
            if (directory.mergeInto(entry.id(), legal.id())) merged++;
            // Внешний идентификатор мода начинает указывать на легальное поселение.
            UUID owner = directory.idOfExternal(entry.source(), entry.externalId());
            if (!legal.id().equals(owner)
                    && directory.linkExternal(legal.id(), entry.source(), entry.externalId())) linked++;
        }
        return new Report(checked, merged, linked);
    }

    /**
     * Слияние поселений сервера.
     *
     * <p>Запуск безопасен и повторяем: он не трогает ни семьи, ни
     * предприятия, ни права собственности, ни деньги.
     */
    public static Report unify(MinecraftServer server) {
        if (server == null) return Report.empty();
        return unify(KingdomSettlementDirectory.get(server));
    }
}
