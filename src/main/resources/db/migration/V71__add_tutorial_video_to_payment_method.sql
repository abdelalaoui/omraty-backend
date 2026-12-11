-- Vidéo démonstrative facultative d'un moyen de paiement, montrée dans l'app entre le choix du
-- moyen et l'écran du code de paiement (sautable). Uploadée par l'admin (voir
-- PaymentMethodService.updateTutorialVideo) ; NULL = pas de vidéo, l'app passe directement au code.
ALTER TABLE payment_method ADD COLUMN tutorial_video_url TEXT;
