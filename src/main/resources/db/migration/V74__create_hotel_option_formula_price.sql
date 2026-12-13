-- Prix des chambres (cartes de l'offre) propres à chaque option d'hôtels : le client qui choisit une
-- option voit et paie ces prix-là (voir OfferFormulaService). Une chambre sans prix pour l'option
-- n'est pas proposée avec cette option. Sans option (départ sans option, app antérieures) : grille
-- du départ (offer_formula_price), inchangée.
CREATE TABLE hotel_option_formula_price (
    hotel_option_id BIGINT NOT NULL REFERENCES promo_hotel_option (id) ON DELETE CASCADE,
    formula_id      BIGINT NOT NULL REFERENCES offer_formula (id) ON DELETE CASCADE,
    price           NUMERIC(12, 2) NOT NULL CHECK (price > 0),
    PRIMARY KEY (hotel_option_id, formula_id)
);

-- Le prix « à partir de » d'une option est désormais calculé depuis ses prix de chambres.
ALTER TABLE promo_hotel_option DROP COLUMN starting_price;
