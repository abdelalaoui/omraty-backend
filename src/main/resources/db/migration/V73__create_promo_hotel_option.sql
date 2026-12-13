-- Options d'hôtels d'un départ de l'offre (package promo) : un hôtel à Médine + un hôtel à La Mecque,
-- choisies par le client sur l'écran des hôtels (entre les conditions et « خدماتنا »).
-- starting_price : prix « à partir de » saisi par l'admin, purement indicatif (le client paie le prix
-- des cartes de l'offre quelle que soit l'option) ; null = pas de prix affiché. Un départ sans option
-- active garde le parcours d'avant (pas d'écran des hôtels).
CREATE TABLE promo_hotel_option (
    id              BIGSERIAL PRIMARY KEY,
    package_id      BIGINT NOT NULL REFERENCES package_promo (package_id) ON DELETE CASCADE,
    medina_hotel_id BIGINT NOT NULL REFERENCES hotel (id) ON DELETE CASCADE,
    mecca_hotel_id  BIGINT NOT NULL REFERENCES hotel (id) ON DELETE CASCADE,
    starting_price  NUMERIC(12, 2) CHECK (starting_price IS NULL OR starting_price >= 0),
    enabled         BOOLEAN NOT NULL DEFAULT TRUE,
    display_order   INT NOT NULL DEFAULT 0,
    created_at      TIMESTAMP NOT NULL DEFAULT now(),
    updated_at      TIMESTAMP NOT NULL DEFAULT now()
);

CREATE INDEX idx_promo_hotel_option_package_id ON promo_hotel_option (package_id);

-- Option choisie pour une réservation de l'offre, avec une copie figée des noms d'hôtels : la
-- réservation reste lisible même si l'option ou un hôtel change ensuite.
CREATE TABLE booking_payment_hotel_option (
    booking_payment_id BIGINT PRIMARY KEY REFERENCES booking_payment (id) ON DELETE CASCADE,
    hotel_option_id    BIGINT REFERENCES promo_hotel_option (id) ON DELETE SET NULL,
    medina_hotel_name  TEXT NOT NULL,
    mecca_hotel_name   TEXT NOT NULL
);
