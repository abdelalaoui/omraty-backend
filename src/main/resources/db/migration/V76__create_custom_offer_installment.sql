-- Proposition payée en plusieurs tranches (voir CustomOfferService) : l'admin fixe le montant payé
-- tout de suite (la proposition elle-même, tranche 1) et programme les suivantes (montant, date
-- d'envoi, date limite). À sa date d'envoi, et une fois la tranche précédente payée, chaque tranche
-- devient une nouvelle proposition envoyée au client par notification (voir
-- CustomOfferInstallmentTask) : l'app la paie comme n'importe quelle proposition.
--
-- root_offer_id : proposition de la tranche 1, qui identifie l'échéancier. La tranche 1 a aussi sa
-- ligne (send_at NULL, status SENT, custom_offer_id = root_offer_id) pour que le total et le reste
-- à payer se lisent ici. custom_offer_id : proposition créée à l'envoi, NULL tant que la tranche
-- est programmée.
CREATE TABLE custom_offer_installment (
    id               BIGSERIAL PRIMARY KEY,
    root_offer_id    BIGINT NOT NULL REFERENCES custom_offer (id),
    sequence         INT NOT NULL CHECK (sequence >= 1),
    amount           NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    send_at          TIMESTAMP,
    expires_at       TIMESTAMP,
    status           VARCHAR(20) NOT NULL DEFAULT 'SCHEDULED'
        CHECK (status IN ('SCHEDULED', 'SENT', 'CANCELLED')),
    custom_offer_id  BIGINT UNIQUE REFERENCES custom_offer (id),
    created_at       TIMESTAMP NOT NULL DEFAULT now(),
    updated_at       TIMESTAMP NOT NULL DEFAULT now(),
    CONSTRAINT uq_custom_offer_installment_sequence UNIQUE (root_offer_id, sequence),
    CONSTRAINT chk_custom_offer_installment_dates
        CHECK (sequence = 1 OR (send_at IS NOT NULL AND expires_at > send_at))
);

CREATE INDEX idx_custom_offer_installment_scheduled
    ON custom_offer_installment (send_at) WHERE status = 'SCHEDULED';
