package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Налоги, пошлины и государственная дань.
 *
 * <p>Ставку устанавливают сами города и государства, включая ноль. Деньги
 * не перемещаются между казнами: служба только записывает обязательство и
 * подтверждает факт оплаты, который уже состоялся физически через
 * банковскую систему.
 */
public final class KingdomStateTaxation extends SavedData {
    public static final String KEY = "kingdom_taxation_v1";

    /** Ставка налога в промилле. */
    public record Rate(UUID subjectId, int perMille, long updatedAt) {}

    private final Map<UUID, Rate> cityRates = new LinkedHashMap<>();

    public static KingdomStateTaxation get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomStateTaxation::load, KingdomStateTaxation::new, KEY);
    }

    // -------------------------------------------------------- ставки

    /** Ставка города в промилле: ноль означает, что налога нет. */
    public int cityRate(UUID townId) {
        Rate rate = cityRates.get(townId);
        return rate == null ? 0 : rate.perMille();
    }

    /** Установка ставки города. Значение вне 0..1000 отклоняется. */
    public boolean setCityRate(UUID townId, int perMille) {
        if (townId == null || perMille < 0 || perMille > 1000) return false;
        cityRates.put(townId, new Rate(townId, perMille, System.currentTimeMillis()));
        setDirty();
        return true;
    }

    /** Ставка государства: берётся из закона «Налогообложение». */
    public int stateRate(MinecraftServer server, UUID stateId) {
        if (server == null || stateId == null) return 0;
        var states = KingdomStateData.get(server);
        try {
            return Integer.parseInt(states.lawValue(stateId, KingdomStateLaws.Law.TAXATION));
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    /** Ставка, которая применяется к городу: собственная города, иначе государства. */
    public int effectiveRate(MinecraftServer server, UUID townId) {
        if (server == null) return 0;
        return effectiveRate(KingdomCivicsData.get(server), KingdomStateData.get(server), townId);
    }

    /** Ставка, которая применяется к городу: форма для проверок без сервера. */
    public int effectiveRate(KingdomCivicsData civics, KingdomStateData states, UUID townId) {
        if (civics == null || states == null || townId == null) return 0;
        var town = civics.townById(townId);
        if (town == null) return 0;
        Rate own = cityRates.get(townId);
        if (own != null) return own.perMille();
        if (town.nation() == null) return 0;
        try {
            return Integer.parseInt(states.lawValue(town.nation(), KingdomStateLaws.Law.TAXATION));
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    // ----------------------------------------------------- обязательства

    /** Начисление государственной дани: создаётся обязательство, а не деньги. */
    public KingdomStateData.Obligation assessTribute(MinecraftServer server, UUID stateId,
                                                      UUID debtorTown, UUID creditor,
                                                      long copper, long dueAt,
                                                      KingdomStateData.Delivery delivery) {
        if (server == null || stateId == null || debtorTown == null) return null;
        if (copper <= 0) return null;
        var states = KingdomStateData.get(server);
        UUID id = UUID.randomUUID();
        if (!states.createObligation(id, stateId, KingdomStateData.ObligationKind.TRIBUTE,
                debtorTown, creditor, copper, dueAt, delivery, System.currentTimeMillis()))
            return null;
        return states.obligation(id);
    }

    /** Начисление налога города. */
    public KingdomStateData.Obligation assessTax(MinecraftServer server, UUID stateId,
                                                  UUID debtorTown, long copper, long dueAt,
                                                  KingdomStateData.Delivery delivery) {
        if (server == null || stateId == null || debtorTown == null) return null;
        if (copper <= 0) return null;
        var states = KingdomStateData.get(server);
        UUID id = UUID.randomUUID();
        if (!states.createObligation(id, stateId, KingdomStateData.ObligationKind.TAX,
                debtorTown, null, copper, dueAt, delivery, System.currentTimeMillis()))
            return null;
        return states.obligation(id);
    }

    /**
     * Подтверждение оплаты обязательства.
     *
     * <p>Вызывается только после того, как деньги физически перешли в
     * казну получателя. Сам сервис не двигает монеты.
     */
    public boolean confirmPayment(MinecraftServer server, UUID obligationId) {
        if (server == null || obligationId == null) return false;
        var states = KingdomStateData.get(server);
        return states.closeObligation(obligationId, KingdomStateData.ObligationStatus.PAID);
    }

    /** Просрочка обязательства: долг фиксируется, но не списывается. */
    public boolean markOverdue(MinecraftServer server, UUID obligationId) {
        if (server == null || obligationId == null) return false;
        var states = KingdomStateData.get(server);
        var obligation = states.obligation(obligationId);
        if (obligation == null || obligation.status() != KingdomStateData.ObligationStatus.OPEN)
            return false;
        return states.closeObligation(obligationId, KingdomStateData.ObligationStatus.OVERDUE);
    }

    /** Открытые обязательства государства. */
    public List<KingdomStateData.Obligation> open(MinecraftServer server, UUID stateId) {
        if (server == null) return List.of();
        return KingdomStateData.get(server).obligations(stateId, KingdomStateData.ObligationStatus.OPEN);
    }

    /** Все обязательства, где указанный город — должник. */
    public List<KingdomStateData.Obligation> debtsOf(MinecraftServer server, UUID townId) {
        if (server == null || townId == null) return List.of();
        List<KingdomStateData.Obligation> result = new ArrayList<>();
        for (var obligation : KingdomStateData.get(server).obligations())
            if (townId.equals(obligation.debtor())) result.add(obligation);
        return List.copyOf(result);
    }

    public static KingdomStateTaxation load(CompoundTag root) {
        KingdomStateTaxation data = new KingdomStateTaxation();
        ListTag rows = root.getList("CityRates", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            if (!row.hasUUID("City")) continue;
            data.cityRates.put(row.getUUID("City"),
                    new Rate(row.getUUID("City"), row.getInt("Rate"), row.getLong("At")));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag rows = new ListTag();
        for (Rate rate : cityRates.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("City", rate.subjectId());
            row.putInt("Rate", rate.perMille());
            row.putLong("At", rate.updatedAt());
            rows.add(row);
        }
        root.put("CityRates", rows);
        return root;
    }
}
