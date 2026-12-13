package com.omraty.backend.repository;

final class HotelOptionTable {

    private HotelOptionTable() {}

    static final String COLUMNS =
            "id, package_id, medina_hotel_id, mecca_hotel_id, enabled, display_order, created_at,"
                    + " updated_at";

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
            "INSERT INTO promo_hotel_option (package_id, medina_hotel_id, mecca_hotel_id, enabled,"
                    + " display_order) VALUES (?, ?, ?, ?, ?) RETURNING "
                    + COLUMNS;

    // Mise à jour partielle (même motif COALESCE que PaymentMethodTable) : null = inchangé.
    static final String UPDATE =
            "UPDATE promo_hotel_option SET package_id = COALESCE(?, package_id), medina_hotel_id ="
                    + " COALESCE(?, medina_hotel_id), mecca_hotel_id = COALESCE(?,"
                    + " mecca_hotel_id), enabled = COALESCE(?, enabled), display_order ="
                    + " COALESCE(?, display_order), updated_at = now() WHERE id = ? RETURNING "
                    + COLUMNS;

    static final String DELETE = "DELETE FROM promo_hotel_option WHERE id = ?";

    // Prix des chambres par option (voir migration V74).
    static final String SELECT_PRICES_BY_OPTION =
            "SELECT formula_id, price FROM hotel_option_formula_price WHERE hotel_option_id = ?";

    static final String SELECT_ALL_PRICES =
            "SELECT hotel_option_id, formula_id, price FROM hotel_option_formula_price";

    static final String UPSERT_PRICE =
            "INSERT INTO hotel_option_formula_price (hotel_option_id, formula_id, price) VALUES (?,"
                    + " ?, ?) ON CONFLICT (hotel_option_id, formula_id) DO UPDATE SET price ="
                    + " EXCLUDED.price";

    static final String DELETE_PRICE =
            "DELETE FROM hotel_option_formula_price WHERE hotel_option_id = ? AND formula_id = ?";

    static final String INSERT_BOOKING_HOTEL_OPTION =
            "INSERT INTO booking_payment_hotel_option (booking_payment_id, hotel_option_id,"
                    + " medina_hotel_name, mecca_hotel_name) VALUES (?, ?, ?, ?)";

    static final String SELECT_BOOKING_HOTEL_OPTIONS =
            "SELECT booking_payment_id, medina_hotel_name, mecca_hotel_name FROM"
                    + " booking_payment_hotel_option";
}
