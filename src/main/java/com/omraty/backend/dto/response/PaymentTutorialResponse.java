package com.omraty.backend.dto.response;

/**
 * GET /payment-methods/{code}/tutorial : vidéo démonstrative du moyen de paiement, montrée dans
 * l'app entre le choix du moyen et l'écran du code de paiement. title est réservé (toujours null
 * pour l'instant, l'app affiche alors un texte par défaut) ; enabled vaut toujours true (sans vidéo
 * active, l'endpoint répond 404).
 */
public record PaymentTutorialResponse(
        String paymentMethod, String videoUrl, String title, boolean enabled) {}
