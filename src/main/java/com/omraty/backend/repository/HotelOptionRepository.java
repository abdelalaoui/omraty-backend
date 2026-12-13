package com.omraty.backend.repository;

import com.omraty.backend.entities.HotelOption;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class HotelOptionRepository {

    private static final RowMapper<HotelOption> ROW_MAPPER =
            (rs, rowNum) ->
                    new HotelOption(
                            rs.getLong("id"),
                            rs.getLong("package_id"),
                            rs.getLong("medina_hotel_id"),
                            rs.getLong("mecca_hotel_id"),
                            rs.getBigDecimal("supplement"),
                            rs.getBoolean("enabled"),
                            rs.getInt("display_order"),
                            rs.getObject("created_at", LocalDateTime.class),
                            rs.getObject("updated_at", LocalDateTime.class));

    private final JdbcTemplate jdbcTemplate;

    public HotelOptionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<HotelOption> findAll() {
        return jdbcTemplate.query(HotelOptionTable.SELECT_ALL, ROW_MAPPER);
    }

    /** Options actives d'un départ, dans leur ordre d'affichage. */
    public List<HotelOption> findEnabledByPackage(long packageId) {
        return jdbcTemplate.query(
                HotelOptionTable.SELECT_ENABLED_BY_PACKAGE, ROW_MAPPER, packageId);
    }

    public Optional<HotelOption> findById(long id) {
        return jdbcTemplate.query(HotelOptionTable.SELECT_BY_ID, ROW_MAPPER, id).stream()
                .findFirst();
    }

    public HotelOption insert(
            long packageId,
            long medinaHotelId,
            long meccaHotelId,
            BigDecimal supplement,
            boolean enabled,
            int displayOrder) {
        return jdbcTemplate
                .query(
                        HotelOptionTable.INSERT,
                        ROW_MAPPER,
                        packageId,
                        medinaHotelId,
                        meccaHotelId,
                        supplement,
                        enabled,
                        displayOrder)
                .stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Échec de la création de l'option"));
    }

    /** Mise à jour partielle : seuls les champs non null sont modifiés. */
    public Optional<HotelOption> update(
            long id,
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            BigDecimal supplement,
            Boolean enabled,
            Integer displayOrder) {
        return jdbcTemplate
                .query(
                        HotelOptionTable.UPDATE,
                        ROW_MAPPER,
                        packageId,
                        medinaHotelId,
                        meccaHotelId,
                        supplement,
                        enabled,
                        displayOrder,
                        id)
                .stream()
                .findFirst();
    }

    public boolean deleteById(long id) {
        return jdbcTemplate.update(HotelOptionTable.DELETE, id) > 0;
    }

    /** Trace de l'option choisie pour une réservation (copie figée, voir migration V73). */
    public void insertBookingHotelOption(
            long bookingPaymentId,
            long hotelOptionId,
            String medinaHotelName,
            String meccaHotelName,
            BigDecimal supplementPerPerson,
            int persons) {
        jdbcTemplate.update(
                HotelOptionTable.INSERT_BOOKING_HOTEL_OPTION,
                bookingPaymentId,
                hotelOptionId,
                medinaHotelName,
                meccaHotelName,
                supplementPerPerson,
                persons);
    }

    /**
     * Hôtels choisis par réservation, indexés par id de paiement : « Médine — La Mecque » (liste
     * admin des réservations).
     */
    public Map<Long, String> findBookingHotelLabels() {
        Map<Long, String> labels = new HashMap<>();
        jdbcTemplate.query(
                HotelOptionTable.SELECT_BOOKING_HOTEL_OPTIONS,
                (RowCallbackHandler)
                        rs ->
                                labels.put(
                                        rs.getLong("booking_payment_id"),
                                        rs.getString("medina_hotel_name")
                                                + " — "
                                                + rs.getString("mecca_hotel_name")));
        return labels;
    }
}
