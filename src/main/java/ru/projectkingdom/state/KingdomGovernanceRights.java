package ru.projectkingdom.state;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import ru.projectkingdom.administration.AdministrativeKind;
import ru.projectkingdom.administration.AdministrativePermissionService;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.administration.MunicipalRole;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Разграничение полномочий между основателем, правителем, мэром, чиновником,
 * казначеем, управляющим предприятием, гражданином, арендатором и посетителем.
 *
 * <p>Полномочия не хранятся и не кэшируются: они вычисляются из живых
 * данных каждый раз. Поэтому снятие с должности отзывает права немедленно —
 * записанного разрешения не остаётся.
 */
public final class KingdomGovernanceRights {
    private KingdomGovernanceRights() {}

    /** Роль участника управления. */
    public enum Role {
        FOUNDER("основатель"),
        RULER("правитель"),
        MAYOR("мэр"),
        OFFICIAL("чиновник"),
        TREASURER("казначей"),
        ENTERPRISE_MANAGER("управляющий предприятием"),
        CITIZEN("гражданин"),
        TENANT("арендатор"),
        VISITOR("посетитель");
        private final String title;
        Role(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Полномочие. */
    public enum Permission {
        MANAGE_LAND("управлять землёй"),
        MANAGE_LEASES("сдавать участки в аренду"),
        APPOINT_OFFICIALS("назначать чиновников"),
        SET_LAWS("устанавливать законы"),
        SET_TAXES("устанавливать налоги"),
        COLLECT_TAX("собирать налоги"),
        MANAGE_TREASURY("распоряжаться казной"),
        MANAGE_CITIZENSHIP("управлять гражданством"),
        FOUND_STATE("основать государство"),
        TRANSFER_POWER("передавать власть"),
        DIPLOMACY("вести дипломатию"),
        MANAGE_ARMY("управлять армией"),
        SET_RELATIONS("менять отношения между государствами");
        private final String title;
        Permission(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Все роли участника на сервере. */
    public static Set<Role> rolesOf(MinecraftServer server, UUID actor) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        if (server == null || actor == null) return roles;
        var civics = KingdomCivicsData.get(server);
        var administration = KingdomAdministrationData.get(server);
        var town = civics.townOf(actor);
        if (town != null) {
            roles.add(Role.CITIZEN);
            if (actor.equals(town.mayor())) roles.add(Role.MAYOR);
            if (actor.equals(administration.founder(town.id()))) roles.add(Role.FOUNDER);
            Set<MunicipalRole> municipal = administration.roles(town.id(), actor);
            for (MunicipalRole role : municipal) {
                if (role == MunicipalRole.TREASURER) roles.add(Role.TREASURER);
                else roles.add(Role.OFFICIAL);
            }
            if (civics.activeTenant(actor, townPlotDimension(civics, town.id()),
                    0, 0, System.currentTimeMillis())) {
                // The role of a tenant is decided per plot, see may().
            }
        }
        var states = KingdomStateData.get(server);
        for (var state : states.states()) {
            if (actor.equals(state.ruler())) roles.add(Role.RULER);
            for (var office : states.offices(state.id())) {
                if (!office.holder().equals(actor)) continue;
                if (office.office() == KingdomStateData.Office.TREASURER) roles.add(Role.TREASURER);
                else roles.add(Role.OFFICIAL);
            }
        }
        return roles;
    }

    private static String townPlotDimension(KingdomCivicsData civics, UUID townId) {
        for (int page = 0; page < 64; page++) {
            var batch = civics.townPlots(townId, page, 32);
            if (batch.isEmpty()) return null;
            return batch.get(0).dimension();
        }
        return null;
    }

    /** Полномочие на уровне государства. */
    public static boolean mayState(MinecraftServer server, UUID actor, UUID stateId,
                                   Permission permission) {
        if (server == null) return false;
        return mayState(KingdomStateData.get(server), actor, stateId, permission);
    }

    /**
     * Полномочие на уровне государства.
     *
     * <p>Форма с явными данными проверяется тестами без сервера: отзыв
     * полномочий не должен зависеть от живого мира.
     */
    public static boolean mayState(KingdomStateData states, UUID actor, UUID stateId,
                                   Permission permission) {
        if (states == null || actor == null || stateId == null || permission == null) return false;
        var state = states.stateById(stateId);
        if (state == null) return false;
        if (actor.equals(state.ruler())) return true;
        var office = switch (permission) {
            case SET_LAWS -> states.office(stateId, KingdomStateData.Office.MINISTER_OF_LAW);
            case SET_TAXES, COLLECT_TAX -> states.office(stateId, KingdomStateData.Office.TAX_COLLECTOR);
            case MANAGE_TREASURY -> states.office(stateId, KingdomStateData.Office.TREASURER);
            case APPOINT_OFFICIALS, MANAGE_CITIZENSHIP ->
                    states.office(stateId, KingdomStateData.Office.CHANCELLOR);
            case MANAGE_ARMY -> states.office(stateId, KingdomStateData.Office.MINISTER_OF_WAR);
            case DIPLOMACY, SET_RELATIONS -> null;
            default -> null;
        };
        if (office != null && actor.equals(office.holder())) {
            // The law of the state may narrow the delegation of power.
            String value = states.lawValue(stateId, KingdomStateLaws.Law.ADMIN_POWERS);
            if ("DELEGATED".equals(value)) return true;
            // Under RULER_ONLY and OFFICE_ONLY the official keeps his own competence
            // but may not appoint other officials.
            return permission != Permission.APPOINT_OFFICIALS;
        }
        return false;
    }

    /** Полномочие на уровне города и его территории. */
    public static boolean mayTown(MinecraftServer server, UUID actor, UUID townId,
                                  Permission permission) {
        if (server == null) return false;
        return mayTown(KingdomCivicsData.get(server), KingdomAdministrationData.get(server),
                actor, townId, permission);
    }

    /** Полномочие на уровне города: форма для проверок без сервера. */
    public static boolean mayTown(KingdomCivicsData civics, KingdomAdministrationData administration,
                                  UUID actor, UUID townId, Permission permission) {
        if (civics == null || administration == null || actor == null || townId == null
                || permission == null) return false;
        var town = civics.townById(townId);
        if (town == null) return false;
        UUID founder = administration.founder(townId);
        Set<MunicipalRole> municipal = administration.roles(townId, actor);
        return switch (permission) {
            case MANAGE_LAND -> AdministrativePermissionService.mayManage(actor, founder, town.mayor(),
                    municipal, AdministrativeKind.LAND_OFFICE);
            case MANAGE_LEASES -> AdministrativePermissionService.mayManage(actor, founder, town.mayor(),
                    municipal, AdministrativeKind.LAND_OFFICE);
            case SET_TAXES, COLLECT_TAX -> AdministrativePermissionService.mayManage(actor, founder,
                    town.mayor(), municipal, AdministrativeKind.CITY_MARKET)
                    || municipal.contains(MunicipalRole.TREASURER);
            case MANAGE_TREASURY -> actor.equals(founder) || actor.equals(town.mayor())
                    || municipal.contains(MunicipalRole.TREASURER);
            default -> false;
        };
    }

    /** Полномочие на конкретном участке: арендатор и управляющий предприятием. */
    public static boolean mayPlot(MinecraftServer server, UUID actor, String dimension,
                                  int chunkX, int chunkZ, Permission permission) {
        if (server == null || actor == null || dimension == null || permission == null) return false;
        var civics = KingdomCivicsData.get(server);
        var plot = civics.plot(dimension, chunkX, chunkZ);
        if (plot == null) return false;
        long now = System.currentTimeMillis();
        if (civics.activeTenant(actor, dimension, chunkX, chunkZ, now)) {
            return permission == Permission.MANAGE_LEASES || permission == Permission.MANAGE_LAND;
        }
        if (civics.workerHasGrant(actor, dimension, chunkX, chunkZ, KingdomCivicsData.Action.BUILD))
            return permission == Permission.MANAGE_LAND;
        return false;
    }

    /** Сводка ролей для интерфейса. */
    public static String describeRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) return Role.VISITOR.title();
        Set<String> titles = new LinkedHashSet<>();
        for (Role role : roles) titles.add(role.title());
        return String.join(", ", titles);
    }
}
