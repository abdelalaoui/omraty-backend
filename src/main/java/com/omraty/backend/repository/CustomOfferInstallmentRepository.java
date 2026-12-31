package com.omraty.backend.repository;

import com.omraty.backend.entities.CustomOfferInstallment;
import com.omraty.backend.entities.enums.CustomOfferInstallmentStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Tranches des propositions payées en plusieurs fois (voir migration V76). */
@Repository
public class CustomOfferInstallmentRepository {

    private static final String COLUMNS =
            "id, root_offer_id, sequence, amount, send_at, expires_at, status, custom_offer_id";

    private static final RowMapper<CustomOfferInstallment> ROW_MAPPER =
            (rs, rowNum) ->
                    new CustomOfferInstallment(
                            rs.getLong("id"),
                            rs.getLong("root_offer_id"),
                            rs.getInt("sequence"),
                            rs.getBigDecimal("amount"),
                            rs.getObject("send_at", LocalDateTime.class),
                            rs.getObject("expires_at", LocalDateTime.class),
                            CustomOfferInstallmentStatus.valueOf(rs.getString("status")),
                            (Long) rs.getObject("custom_offer_id", Long.class));

    private final JdbcTemplate jdbcTemplate;

    public CustomOfferInstallmentRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Tranche 1 : la proposition elle-même, déjà envoyée. */
    public CustomOfferInstallment insertFirst(long rootOfferId, BigDecimal amount) {
        return insert(
                "INSERT INTO custom_offer_installment (root_offer_id, sequence, amount, status,"
                        + " custom_offer_id) VALUES (?, 1, ?, 'SENT', ?) RETURNING "
                        + COLUMNS,
                rootOfferId,
                amount,
                rootOfferId);
    }

    /** Tranche suivante, programmée. */
    public CustomOfferInstallment insertScheduled(
            long rootOfferId,
            int sequence,
            BigDecimal amount,
            LocalDateTime sendAt,
            LocalDateTime expiresAt) {
        return insert(
                "INSERT INTO custom_offer_installment (root_offer_id, sequence, amount, send_at,"
                        + " expires_at) VALUES (?, ?, ?, ?, ?) RETURNING "
                        + COLUMNS,
                rootOfferId,
                sequence,
                amount,
                sendAt,
                expiresAt);
    }

    private CustomOfferInstallment insert(String sql, Object... args) {
        return jdbcTemplate.query(sql, ROW_MAPPER, args).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Échec de la création de la tranche"));
    }

    /** Toutes les tranches, par échéancier puis par numéro (liste admin). */
    public List<CustomOfferInstallment> findAll() {
        return jdbcTemplate.query(
                "SELECT "
                        + COLUMNS
                        + " FROM custom_offer_installment ORDER BY root_offer_id, sequence",
                ROW_MAPPER);
    }

    /** Échéancier complet, par numéro de tranche. */
    public List<CustomOfferInstallment> findByRootOfferId(long rootOfferId) {
        return jdbcTemplate.query(
                "SELECT "
                        + COLUMNS
                        + " FROM custom_offer_installment WHERE root_offer_id = ? ORDER BY"
                        + " sequence",
                ROW_MAPPER,
                rootOfferId);
    }

    /** Tranche portée par cette proposition, si elle fait partie d'un échéancier. */
    public Optional<CustomOfferInstallment> findByCustomOfferId(long customOfferId) {
        return jdbcTemplate
                .query(
                        "SELECT "
                                + COLUMNS
                                + " FROM custom_offer_installment WHERE custom_offer_id = ?",
                        ROW_MAPPER,
                        customOfferId)
                .stream()
                .findFirst();
    }

    /** Tranches pas encore envoyées, les plus anciennes d'abord. */
    public List<CustomOfferInstallment> findScheduled() {
        return jdbcTemplate.query(
                "SELECT "
                        + COLUMNS
                        + " FROM custom_offer_installment WHERE status = 'SCHEDULED' ORDER BY"
                        + " root_offer_id, sequence",
                ROW_MAPPER);
    }

    /**
     * Verrouille la tranche si elle est encore programmée : empêche deux envois concurrents de la
     * même tranche (deux instances du serveur, par exemple).
     */
    public Optional<CustomOfferInstallment> lockIfScheduled(long id) {
        return jdbcTemplate
                .query(
                        "SELECT "
                                + COLUMNS
                                + " FROM custom_offer_installment WHERE id = ? AND status ="
                                + " 'SCHEDULED' FOR UPDATE SKIP LOCKED",
                        ROW_MAPPER,
                        id)
                .stream()
                .findFirst();
    }

    public void markSent(long id, long customOfferId) {
        jdbcTemplate.update(
                "UPDATE custom_offer_installment SET status = 'SENT', custom_offer_id = ?,"
                        + " updated_at = now() WHERE id = ?",
                customOfferId,
                id);
    }

    /**
     * Nouveau montant et nouvelles dates d'une tranche, seulement si elle est encore programmée
     * (une tranche en cours d'envoi est verrouillée par l'envoi, puis n'est plus SCHEDULED).
     */
    public Optional<CustomOfferInstallment> updateScheduled(
            long id, BigDecimal amount, LocalDateTime sendAt, LocalDateTime expiresAt) {
        return jdbcTemplate
                .query(
                        "UPDATE custom_offer_installment SET amount = ?, send_at = ?, expires_at ="
                                + " ?, updated_at = now() WHERE id = ? AND status = 'SCHEDULED'"
                                + " RETURNING "
                                + COLUMNS,
                        ROW_MAPPER,
                        amount,
                        sendAt,
                        expiresAt,
                        id)
                .stream()
                .findFirst();
    }

    public int cancel(long id) {
        return jdbcTemplate.update(
                "UPDATE custom_offer_installment SET status = 'CANCELLED', updated_at = now()"
                        + " WHERE id = ? AND status = 'SCHEDULED'",
                id);
    }

    /**
     * Tranches annulées jamais envoyées après la tranche sequence : de nouveau programmées (voir
     * CustomOfferService.reactivate).
     */
    public int restoreCancelledAfter(long rootOfferId, int sequence) {
        return jdbcTemplate.update(
                "UPDATE custom_offer_installment SET status = 'SCHEDULED', updated_at = now()"
                        + " WHERE root_offer_id = ? AND sequence > ? AND status = 'CANCELLED' AND"
                        + " custom_offer_id IS NULL",
                rootOfferId,
                sequence);
    }

    /** Tranches encore programmées de cet échéancier : elles ne seront pas envoyées. */
    public int cancelScheduled(long rootOfferId) {
        return jdbcTemplate.update(
                "UPDATE custom_offer_installment SET status = 'CANCELLED', updated_at = now()"
                        + " WHERE root_offer_id = ? AND status = 'SCHEDULED'",
                rootOfferId);
    }
}
