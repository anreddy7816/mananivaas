package com.mananivaas.membership;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

import com.mananivaas.membership.Permission;
import com.mananivaas.membership.Role;

/** Pins the role matrix so changes are deliberate (docs/role-matrix.md). */
class PermissionTest {

    @Test
    void residentsCannotAdministerOrSeeOthers() {
        Set<Role> r = Set.of(Role.RESIDENT);
        assertThat(Permission.SETTINGS_READ.grantedToAny(r)).isTrue();
        assertThat(Permission.FLATS_READ_OWN.grantedToAny(r)).isTrue();
        assertThat(Permission.FLATS_READ_ALL.grantedToAny(r)).isFalse();
        assertThat(Permission.MEMBERS_READ.grantedToAny(r)).isFalse();
        assertThat(Permission.FLATS_WRITE.grantedToAny(r)).isFalse();
        assertThat(Permission.IMPORT.grantedToAny(r)).isFalse();
        assertThat(Permission.AUDIT_READ.grantedToAny(r)).isFalse();
    }

    @Test
    void treasurerReadsButDoesNotAdminister() {
        Set<Role> t = Set.of(Role.TREASURER);
        assertThat(Permission.FLATS_READ_ALL.grantedToAny(t)).isTrue();
        assertThat(Permission.MEMBERS_READ.grantedToAny(t)).isTrue();
        assertThat(Permission.MEMBERS_WRITE.grantedToAny(t)).isFalse();
        assertThat(Permission.SETTINGS_WRITE.grantedToAny(t)).isFalse();
        assertThat(Permission.IMPORT.grantedToAny(t)).isFalse();
    }

    @Test
    void adminHasEveryM1Permission() {
        for (Permission p : Permission.values()) {
            assertThat(p.grantedToAny(Set.of(Role.APARTMENT_ADMIN))).as(p.name()).isTrue();
        }
    }

    @Test
    void multipleRolesCombine() {
        assertThat(Permission.MEMBERS_READ.grantedToAny(Set.of(Role.RESIDENT, Role.TREASURER))).isTrue();
    }
}
