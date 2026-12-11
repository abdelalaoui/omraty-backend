-- Secondes de la vidéo démonstrative (voir V71) que le client doit regarder avant de pouvoir la
-- passer dans l'app, réglables par l'admin pour chaque moyen de paiement (0 = passable tout de suite).
ALTER TABLE payment_method ADD COLUMN tutorial_min_watch_seconds INT NOT NULL DEFAULT 10;
