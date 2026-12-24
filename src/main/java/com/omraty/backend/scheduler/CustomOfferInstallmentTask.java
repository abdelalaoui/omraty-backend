package com.omraty.backend.scheduler;

import com.omraty.backend.service.CustomOfferService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tranches de propositions programmées (voir migration V76) : chaque minute, envoie au client
 * celles dont la date d'envoi est passée et la tranche précédente payée, et annule celles dont la
 * précédente a expiré ou a été annulée (voir CustomOfferService.processScheduledInstallment). Une
 * transaction par tranche : l'échec de l'une n'empêche pas l'envoi des autres.
 */
@Component
public class CustomOfferInstallmentTask {

    private static final Logger log = LoggerFactory.getLogger(CustomOfferInstallmentTask.class);

    private final CustomOfferService customOfferService;

    public CustomOfferInstallmentTask(CustomOfferService customOfferService) {
        this.customOfferService = customOfferService;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void sendDueInstallments() {
        for (long installmentId : customOfferService.scheduledInstallmentIds()) {
            try {
                if (customOfferService.processScheduledInstallment(installmentId)) {
                    log.info("Tranche de proposition envoyée au client (id={})", installmentId);
                }
            } catch (RuntimeException e) {
                log.error(
                        "Échec de l'envoi de la tranche de proposition {} : nouvel essai à la"
                                + " prochaine minute",
                        installmentId,
                        e);
            }
        }
    }
}
