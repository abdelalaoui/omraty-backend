package com.omraty.backend.dto.response;

/**
 * GET /payment-methods/{code}/tutorial : vidéo démonstrative du moyen de paiement, montrée dans
 * l'app entre le choix du moyen et l'écran du code de paiement. title est réservé (toujours null
 * pour l'instant, l'app affiche alors un texte par défaut) ; enabled vaut toujours true (sans vidéo
 * active, l'endpoint répond 404). minWatchSeconds : secondes à regarder avant de pouvoir passer la
 * vidéo (réglé par l'admin, 0 = passable tout de suite).
 */
public record PaymentTutorialResponse(
        String paymentMethod,
        String videoUrl,
        String title,
        boolean enabled,
        int minWatchSeconds) {}
