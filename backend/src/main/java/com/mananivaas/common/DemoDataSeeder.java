package com.mananivaas.common;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.identity.User;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.membership.FlatMember;
import com.mananivaas.membership.FlatMemberRepository;
import com.mananivaas.membership.Membership;
import com.mananivaas.membership.MembershipRepository;
import com.mananivaas.membership.Role;
import com.mananivaas.tenancy.Apartment;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.Block;
import com.mananivaas.tenancy.BlockRepository;
import com.mananivaas.tenancy.Flat;
import com.mananivaas.tenancy.FlatRepository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Fictional demo data for local development ONLY (profile {@code dev} and
 * {@code app.demo.seed-enabled=true}). Two societies so tenant isolation can be tried by hand.
 * No real people: names are "Demo Resident NN", emails use the reserved {@code .test} TLD.
 */
@Component
@Profile("dev")
public class DemoDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final AppProperties props;
    private final ApartmentRepository apartments;
    private final UserRepository users;
    private final MembershipRepository memberships;
    private final BlockRepository blocks;
    private final FlatRepository flats;
    private final FlatMemberRepository flatMembers;
    private final PasswordEncoder encoder;
    private final DemoBillingSeeder billing;

    @PersistenceContext
    private EntityManager entityManager;

    public DemoDataSeeder(AppProperties props, ApartmentRepository apartments, UserRepository users,
                          MembershipRepository memberships, BlockRepository blocks, FlatRepository flats,
                          FlatMemberRepository flatMembers, PasswordEncoder encoder, DemoBillingSeeder billing) {
        this.props = props;
        this.apartments = apartments;
        this.users = users;
        this.memberships = memberships;
        this.blocks = blocks;
        this.flats = flats;
        this.flatMembers = flatMembers;
        this.encoder = encoder;
        this.billing = billing;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (props.demo() == null || !props.demo().seedEnabled() || apartments.count() > 0) {
            return;
        }
        String password = props.demo().password();
        if (password == null || password.length() < 10) {
            log.warn("Demo seed skipped: app.demo.password must be at least 10 characters");
            return;
        }
        String hash = encoder.encode(password); // one hash reused for all demo users (dev only)

        User platform = user("Demo Platform Admin", "platform@myapartment.test", hash);
        platform.grantSuperAdmin();

        Apartment gv = apartments.save(new Apartment("Green View Residency (Demo)", "GVR-DEMO", "Demo address, Guntur", "en-IN", null));
        Block a = blocks.save(new Block(gv.getId(), "A", "Block A", null));
        Block b = blocks.save(new Block(gv.getId(), "B", "Block B", null));
        User gvAdmin = user("Demo Admin", "admin@greenview.test", hash);
        member(gv, gvAdmin, Role.APARTMENT_ADMIN);
        User gvTreasurer = user("Demo Treasurer", "treasurer@greenview.test", hash);
        member(gv, gvTreasurer, Role.TREASURER);
        List<UUID> gvFlats = new ArrayList<>();
        LocalDate start = LocalDate.of(2026, 1, 1);
        for (int i = 1; i <= 50; i++) {
            Block blk = i <= 25 ? a : b;
            int n = i <= 25 ? i : i - 25;
            String code = (100 * ((n - 1) / 5 + 1) + ((n - 1) % 5 + 1)) + "";
            Flat f = flats.save(new Flat(gv.getId(), blk.getId(), code, new BigDecimal("1200.00"), null));
            gvFlats.add(f.getId());
            Membership m = member(gv, user(String.format("Demo Resident %02d", i), String.format("resident%02d@greenview.test", i), hash), Role.RESIDENT);
            flatMembers.save(new FlatMember(gv.getId(), f.getId(), m.getId(), FlatMember.Relationship.OWNER, start, true, null));
        }

        Apartment ls = apartments.save(new Apartment("Lake Side Towers (Demo)", "LST-DEMO", "Demo address, Vijayawada", "te-IN", null));
        member(ls, user("Demo Lake Admin", "admin@lakeside.test", hash), Role.APARTMENT_ADMIN);
        for (int i = 1; i <= 10; i++) {
            Flat f = flats.save(new Flat(ls.getId(), null, "G" + i, null, null));
            Membership m = member(ls, user(String.format("Demo Lake Resident %02d", i), String.format("resident%02d@lakeside.test", i), hash), Role.RESIDENT);
            flatMembers.save(new FlatMember(ls.getId(), f.getId(), m.getId(), FlatMember.Relationship.OWNER, start, true, null));
        }
        entityManager.flush(); // billing services read flats/occupancy via JDBC
        billing.seed(gv.getId(), gvAdmin.getId(), gvTreasurer.getId(), gvFlats);
        log.info("Demo data seeded: 2 fictional societies (GVR-DEMO with 50 flats and M2 billing data, LST-DEMO with 10 flats)");
    }

    private User user(String name, String email, String hash) {
        User u = new User(name, email, null, "en-IN");
        u.activateWithPassword(hash);
        return users.save(u);
    }

    private Membership member(Apartment apt, User u, Role role) {
        Membership m = new Membership(apt.getId(), u.getId(), role, null);
        m.setStatus(Membership.Status.ACTIVE);
        return memberships.save(m);
    }
}
