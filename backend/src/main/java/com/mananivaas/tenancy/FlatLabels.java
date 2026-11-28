package com.mananivaas.tenancy;

import java.sql.Array;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Human labels like "A-101" for flats, always scoped to one tenant. */
@Component
public class FlatLabels {
    private final JdbcTemplate jdbc;

    public FlatLabels(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, String> labels(UUID apartmentId, Collection<UUID> flatIds) {
        Map<UUID, String> out = new HashMap<>();
        if (flatIds.isEmpty()) {
            return out;
        }
        jdbc.query(con -> {
            var ps = con.prepareStatement("""
                    SELECT f.id, CASE WHEN b.code IS NULL THEN f.flat_code ELSE b.code || '-' || f.flat_code END AS label
                    FROM flats f LEFT JOIN blocks b ON b.apartment_id = f.apartment_id AND b.id = f.block_id
                    WHERE f.apartment_id = ? AND f.id = ANY (?)
                    """);
            ps.setObject(1, apartmentId);
            Array arr = con.createArrayOf("uuid", flatIds.toArray());
            ps.setArray(2, arr);
            return ps;
        }, rs -> {
            out.put(rs.getObject("id", UUID.class), rs.getString("label"));
        });
        return out;
    }

    public static String label(String blockCode, String flatCode) {
        return blockCode == null ? flatCode : blockCode + "-" + flatCode;
    }
}
