package com.omraty.backend.exception;

public class HotelOptionException extends RuntimeException {

    HotelOptionException(String message) {
        super(message);
    }

    /**
     * Option invalide : création/modification admin incohérente (hôtel absent ou dans la mauvaise
     * ville, départ hors offre...) ou option choisie à la réservation qui n'appartient pas au
     * départ / est désactivée — 400.
     */
    public static class InvalidHotelOptionRequestException extends HotelOptionException {
        public InvalidHotelOptionRequestException(String message) {
            super(message);
        }
    }

    /** PATCH/DELETE /admin/hotel-options/{id} pour un id inexistant — 404. */
    public static class HotelOptionNotFoundException extends HotelOptionException {
        public HotelOptionNotFoundException(String message) {
            super(message);
        }
    }
}
