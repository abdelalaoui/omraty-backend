package com.omraty.backend.repository;

final class HotelOptionTable {

    private HotelOptionTable() {}

    static final String COLUMNS =
            "id, package_id, medina_hotel_id, mecca_hotel_id, supplement, enabled, display_order,"
                    + " created_at, updated_at";

    static final String SELECT_ALL =
            "SELECT " + COLUMNS + " FROM promo_hotel_option ORDER BY package_id, display_order, id";

    static final String SELECT_ENABLED_BY_PACKAGE =
            "SELECT "
                    + COLUMNS
                    + " FROM promo_hotel_option WHERE package_id = ? AND enabled = TRUE"
                    + " ORDER BY display_order, id";

    static final String SELECT_BY_ID =
            "SELECT " + COLUMNS + " FROM promo_hotel_option WHERE id = ?";

    static final String INSERT =
            "INSERT INTO promo_hotel_option (package_id, medina_hotel_id, mecca_hotel_id,"
                    + " supplement, enabled, display_order) VALUES (?, ?, ?, ?, ?, ?) RETURNING "
                    + COLUMNS;

    // Mise à jour partielle (même motif COALESCE que PaymentMethodTable) : null = inchangé.
    static final String UPDATE =
            "UPDATE promo_hotel_option SET package_id = COALESCE(?, package_id), medina_hotel_id ="
                    + " COALESCE(?, medina_hotel_id), mecca_hotel_id = COALESCE(?,"
                    + " mecca_hotel_id), supplement = COALESCE(?, supplement), enabled ="
                    + " COALESCE(?, enabled), display_order = COALESCE(?, display_order),"
                    + " updated_at = now() WHERE id = ? RETURNING "
                    + COLUMNS;

    static final String DELETE = "DELETE FROM promo_hotel_option WHERE id = ?";

    static final String INSERT_BOOKING_HOTEL_OPTION =
            "INSERT INTO booking_payment_hotel_option (booking_payment_id, hotel_option_id,"
                    + " medina_hotel_name, mecca_hotel_name, supplement_per_person, persons) VALUES"
                    + " (?, ?, ?, ?, ?, ?)";

    static final String SELECT_BOOKING_HOTEL_OPTIONS =
            "SELECT booking_payment_id, medina_hotel_name, mecca_hotel_name FROM"
                    + " booking_payment_hotel_option";
}
