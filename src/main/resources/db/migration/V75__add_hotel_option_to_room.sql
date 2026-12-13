-- Chambres propres à une option d'hôtels (voir HotelOptionService) : les deux options d'un départ
-- sont dans des hôtels différents, leurs chambres (et donc les lits des chambres de 5) ne sont pas
-- partagées. NULL : chambre hors option (catalogue, départ sans option, app antérieures). Si
-- l'option est supprimée, ses chambres restent (réservations) mais ne lui sont plus rattachées.
ALTER TABLE room
    ADD COLUMN hotel_option_id BIGINT REFERENCES promo_hotel_option (id) ON DELETE SET NULL;

CREATE INDEX idx_room_package_type_hotel_option ON room (package_id, type, hotel_option_id);
