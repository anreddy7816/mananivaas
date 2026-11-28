package com.mananivaas.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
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

/** Builds fictional test data directly through repositories. */
@Component
public class Fixtures {
    public static final String PASSWORD = "Correct-Horse-9";

    private final ApartmentRepository apartments;
    private final UserRepository users;
    private final MembershipRepository memberships;
    private final BlockRepository blocks;
    private final FlatRepository flats;
    private final FlatMemberRepository flatMembers;
    private final PasswordEncoder encoder;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private String passwordHash;

    public Fixtures(ApartmentRepository apartments, UserRepository users, MembershipRepository memberships, BlockRepository blocks,
                    FlatRepository flats, FlatMemberRepository flatMembers, PasswordEncoder encoder, TransactionTemplate tx,
                    ObjectMapper json) {
        this.apartments = apartments;
        this.users = users;
        this.memberships = memberships;
        this.blocks = blocks;
        this.flats = flats;
        this.flatMembers = flatMembers;
        this.encoder = encoder;
        this.tx = tx;
        this.json = json;
    }

    private String hash() {
        if (passwordHash == null) {
            passwordHash = encoder.encode(PASSWORD);
        }
        return passwordHash;
    }

    public Apartment apartment(String code) {
        return tx.execute(s -> apartments.save(new Apartment("Society " + code, code, null, "en-IN", null)));
    }

    public User activeUser(String name, String email) {
        return tx.execute(s -> {
            User u = new User(name, email, null, "en-IN");
            u.activateWithPassword(hash());
            return users.save(u);
        });
    }

    public User superAdmin(String email) {
        return tx.execute(s -> {
            User u = new User("Platform", email, null, "en-IN");
            u.activateWithPassword(hash());
            u.grantSuperAdmin();
            return users.save(u);
        });
    }

    public Membership member(Apartment apt, User u, Role role) {
        return tx.execute(s -> {
            Membership m = new Membership(apt.getId(), u.getId(), role, null);
            m.setStatus(Membership.Status.ACTIVE);
            return memberships.save(m);
        });
    }

    public Block block(Apartment apt, String code) {
        return tx.execute(s -> blocks.save(new Block(apt.getId(), code, null, null)));
    }

    public Flat flat(Apartment apt, Block block, String code) {
        return tx.execute(s -> flats.save(new Flat(apt.getId(), block == null ? null : block.getId(), code, null, null)));
    }

    public FlatMember assign(Apartment apt, Flat flat, Membership m) {
        return tx.execute(s -> flatMembers.save(new FlatMember(apt.getId(), flat.getId(), m.getId(),
                FlatMember.Relationship.OWNER, LocalDate.of(2026, 1, 1), true, null)));
    }

    /** A society with an admin, treasurer, two residents each in their own flat. */
    public record Society(Apartment apartment, User admin, User treasurer, User resident1, User resident2,
                          Flat flat1, Flat flat2, Membership adminMembership, Membership resident1Membership) {
        public UUID id() {
            return apartment.getId();
        }
    }

    public Society society(String code) {
        Apartment a = apartment(code);
        String d = code.toLowerCase();
        User admin = activeUser("Admin " + code, "admin@" + d + ".test");
        User treasurer = activeUser("Treasurer " + code, "treasurer@" + d + ".test");
        User r1 = activeUser("Resident One " + code, "r1@" + d + ".test");
        User r2 = activeUser("Resident Two " + code, "r2@" + d + ".test");
        Membership am = member(a, admin, Role.APARTMENT_ADMIN);
        member(a, treasurer, Role.TREASURER);
        Membership m1 = member(a, r1, Role.RESIDENT);
        Membership m2 = member(a, r2, Role.RESIDENT);
        Block b = block(a, "A");
        Flat f1 = flat(a, b, "101");
        Flat f2 = flat(a, b, "102");
        assign(a, f1, m1);
        assign(a, f2, m2);
        return new Society(a, admin, treasurer, r1, r2, f1, f2, am, m1);
    }

    public String login(MockMvc mvc, String email) throws Exception {
        return loginWith(mvc, email, PASSWORD);
    }

    public String loginWith(MockMvc mvc, String email, String password) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("identifier", email, "password", password))))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("accessToken").asText();
    }
}
