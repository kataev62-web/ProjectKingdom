package ru.projectkingdom.state;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.administration.AdministrativeKind;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.administration.MunicipalRole;
import ru.projectkingdom.npc.KingdomCivicsData;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Полномочия: разграничение ролей и немедленный отзыв прав при снятии с
 * должности.
 */
class KingdomGovernanceRightsTest {

    @Test void theRulerHasEveryStatePermission() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        states.createState(state, "Север", null, ruler, "", 1L);
        for (var permission : KingdomGovernanceRights.Permission.values())
            assertTrue(KingdomGovernanceRights.mayState(states, ruler, state, permission),
                    "правитель должен иметь право " + permission);
    }

    @Test void aStrangerHasNoStatePermission() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        states.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        for (var permission : KingdomGovernanceRights.Permission.values())
            assertFalse(KingdomGovernanceRights.mayState(states, UUID.randomUUID(), state, permission));
    }

    @Test void theMinisterOfLawMaySetTheLawsAndLosesTheRightAfterDismissal() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID minister = UUID.randomUUID();
        states.createState(state, "Север", null, ruler, "", 1L);
        states.grantCitizenship(state, minister, 2L);
        states.appointOffice(state, KingdomStateData.Office.MINISTER_OF_LAW, minister, 3L);

        assertTrue(KingdomGovernanceRights.mayState(states, minister, state,
                KingdomGovernanceRights.Permission.SET_LAWS));
        states.dismissOffice(state, KingdomStateData.Office.MINISTER_OF_LAW);
        assertFalse(KingdomGovernanceRights.mayState(states, minister, state,
                KingdomGovernanceRights.Permission.SET_LAWS),
                "после снятия с должности право отзывается немедленно");
    }

    @Test void theTaxCollectorMayCollectButNotSpend() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID collector = UUID.randomUUID();
        states.createState(state, "Север", null, ruler, "", 1L);
        states.grantCitizenship(state, collector, 2L);
        states.appointOffice(state, KingdomStateData.Office.TAX_COLLECTOR, collector, 3L);
        assertTrue(KingdomGovernanceRights.mayState(states, collector, state,
                KingdomGovernanceRights.Permission.COLLECT_TAX));
        assertFalse(KingdomGovernanceRights.mayState(states, collector, state,
                KingdomGovernanceRights.Permission.MANAGE_TREASURY));
    }

    @Test void theLawMayForbidTheDelegationOfPower() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID chancellor = UUID.randomUUID();
        states.createState(state, "Север", null, ruler, "", 1L);
        states.grantCitizenship(state, chancellor, 2L);
        states.appointOffice(state, KingdomStateData.Office.CHANCELLOR, chancellor, 3L);

        // По умолчанию чиновник не передаёт полномочия дальше.
        assertFalse(KingdomGovernanceRights.mayState(states, chancellor, state,
                KingdomGovernanceRights.Permission.APPOINT_OFFICIALS),
                "без закона делегировать полномочия нельзя");
        // Своя компетенция чиновника при этом остаётся.
        assertTrue(KingdomGovernanceRights.mayState(states, chancellor, state,
                KingdomGovernanceRights.Permission.MANAGE_CITIZENSHIP));

        states.setLaw(state, KingdomStateLaws.Law.ADMIN_POWERS, "DELEGATED", 4L);
        assertTrue(KingdomGovernanceRights.mayState(states, chancellor, state,
                KingdomGovernanceRights.Permission.APPOINT_OFFICIALS),
                "закон DELEGATED разрешает делегирование");
    }

    @Test void theMayorAndTheFounderManageTheLandOfTheCity() {
        var civics = new KingdomCivicsData();
        var administration = new KingdomAdministrationData();
        UUID mayor = UUID.randomUUID();
        civics.foundTown(mayor, "Хутор");
        var town = civics.townOf(mayor);
        administration.ensureFounder(town.id(), mayor);
        assertTrue(KingdomGovernanceRights.mayTown(civics, administration, mayor, town.id(),
                KingdomGovernanceRights.Permission.MANAGE_LAND));
        assertFalse(KingdomGovernanceRights.mayTown(civics, administration, UUID.randomUUID(),
                town.id(), KingdomGovernanceRights.Permission.MANAGE_LAND));
    }

    @Test void theTreasurerOfTheCityMaySpendTheTreasury() {
        var civics = new KingdomCivicsData();
        var administration = new KingdomAdministrationData();
        UUID mayor = UUID.randomUUID();
        civics.foundTown(mayor, "Хутор");
        var town = civics.townOf(mayor);
        administration.ensureFounder(town.id(), mayor);
        UUID treasurer = UUID.randomUUID();
        civics.joinTown(treasurer, town.id());
        assertTrue(administration.appoint(town.id(), mayor, mayor, treasurer, MunicipalRole.TREASURER));
        assertTrue(KingdomGovernanceRights.mayTown(civics, administration, treasurer, town.id(),
                KingdomGovernanceRights.Permission.MANAGE_TREASURY));
        assertTrue(administration.revoke(town.id(), mayor, mayor, treasurer, MunicipalRole.TREASURER));
        assertFalse(KingdomGovernanceRights.mayTown(civics, administration, treasurer, town.id(),
                KingdomGovernanceRights.Permission.MANAGE_TREASURY),
                "после увольнения казначея право отзывается немедленно");
    }

    @Test void rolesAreDescribedForTheInterface() {
        var roles = new java.util.LinkedHashSet<KingdomGovernanceRights.Role>();
        roles.add(KingdomGovernanceRights.Role.RULER);
        roles.add(KingdomGovernanceRights.Role.MAYOR);
        String text = KingdomGovernanceRights.describeRoles(roles);
        assertTrue(text.contains("правитель"));
        assertTrue(text.contains("мэр"));
        assertEquals("посетитель", KingdomGovernanceRights.describeRoles(java.util.Set.of()));
    }

    @Test void theLandOfficePermissionIsNotGivenToAStranger() {
        var civics = new KingdomCivicsData();
        var administration = new KingdomAdministrationData();
        UUID mayor = UUID.randomUUID();
        civics.foundTown(mayor, "Хутор");
        var town = civics.townOf(mayor);
        administration.ensureFounder(town.id(), mayor);
        assertFalse(KingdomGovernanceRights.mayTown(civics, administration, UUID.randomUUID(),
                town.id(), KingdomGovernanceRights.Permission.MANAGE_LEASES));
        assertNotNull(AdministrativeKind.LAND_OFFICE);
    }
}
