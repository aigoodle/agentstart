package io.aigoodle.organization;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Atomic single-row reservations and cursor/lease initialization. */
record OrganizationSql(JdbcTemplate db, boolean mysql) {
    OrganizationSql(JdbcTemplate db) {
        this(db, Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>)
                connection -> "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName()))));
    }

    // MySQL can report 1 for a no-op duplicate update. Only a successful plain INSERT owns a claim.
    boolean claim(String insert, Object... args) {
        if (!mysql) return db.update(insert + " ON CONFLICT DO NOTHING", args) == 1;
        try {
            return db.update(insert, args) == 1;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    // Take the write lock directly for rows that are about to be updated. Do not reset existing values.
    void ensure(String insert, Object... args) {
        db.update(insert + (mysql ? " ON DUPLICATE KEY UPDATE tenant_id=tenant_id" : " ON CONFLICT DO NOTHING"), args);
    }

    // A MySQL repeatable-read snapshot may predate the competing reservation.
    String current(String select) {
        return mysql ? select + " FOR SHARE" : select;
    }
}
