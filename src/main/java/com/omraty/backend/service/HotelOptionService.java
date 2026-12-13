package com.omraty.backend.service;

import com.omraty.backend.entities.Hotel;
import com.omraty.backend.entities.HotelOption;
import com.omraty.backend.entities.OfferFormula;
import com.omraty.backend.entities.PromoPackage;
import com.omraty.backend.entities.enums.HotelCity;
import com.omraty.backend.entities.enums.OfferFormulaAction;
import com.omraty.backend.exception.HotelOptionException;
import com.omraty.backend.repository.HotelOptionRepository;
import com.omraty.backend.repository.HotelRepository;
import com.omraty.backend.repository.OfferFormulaRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Options d'hôtels des départs de l'offre (voir migrations V73, V74) : le client choisit, entre les
 * conditions et « خدماتنا », un couple hôtel Médine + hôtel La Mecque. Chaque option a ses propres
 * prix de chambres (cartes de l'offre) : le client qui la choisit voit et paie ces prix (voir
 * OfferFormulaService), et l'option est enregistrée avec sa réservation.
 *
 * <p>Compatibilité : une réservation sans option (app antérieures à l'écran des hôtels, ou départ
 * sans option) reste acceptée, aux prix du départ.
 */
@Service
public class HotelOptionService {

    /** Taille de la chambre partagée : sa carte est au prix d'un lit (une personne). */
    private static final int SHARED_ROOM_CAPACITY = 5;

    /** Option résolue pour une réservation, avec ses deux hôtels. */
    public record ResolvedHotelOption(HotelOption option, Hotel medinaHotel, Hotel meccaHotel) {}

    /** Option affichée dans l'app : ses hôtels et son prix « à partir de » par personne. */
    public record HotelOptionView(
            HotelOption option, Hotel medinaHotel, Hotel meccaHotel, BigDecimal startingPrice) {}

    private final HotelOptionRepository hotelOptionRepository;
    private final HotelRepository hotelRepository;
    private final OfferFormulaRepository offerFormulaRepository;
    private final PromoPackageService promoPackageService;

    public HotelOptionService(
            HotelOptionRepository hotelOptionRepository,
            HotelRepository hotelRepository,
            OfferFormulaRepository offerFormulaRepository,
            PromoPackageService promoPackageService) {
        this.hotelOptionRepository = hotelOptionRepository;
        this.hotelRepository = hotelRepository;
        this.offerFormulaRepository = offerFormulaRepository;
        this.promoPackageService = promoPackageService;
    }

    /**
     * Options actives d'un départ pour l'écran des hôtels de l'app, avec leur prix « à partir de »
     * : la chambre la moins chère de l'option ramenée à une personne. Les options dont un hôtel a
     * disparu sont ignorées.
     */
    public List<HotelOptionView> getOptionsForPackage(long packageId) {
        List<OfferFormula> formulas = offerFormulaRepository.findAll();
        List<HotelOptionView> views = new ArrayList<>();
        for (HotelOption option : hotelOptionRepository.findEnabledByPackage(packageId)) {
            Optional<Hotel> medina = hotelRepository.findById(option.medinaHotelId());
            Optional<Hotel> mecca = hotelRepository.findById(option.meccaHotelId());
            if (medina.isEmpty() || mecca.isEmpty()) {
                continue;
            }
            views.add(
                    new HotelOptionView(
                            option,
                            medina.get(),
                            mecca.get(),
                            cheapestPricePerPerson(
                                    formulas, hotelOptionRepository.findPrices(option.id()))));
        }
        return views;
    }

    private static BigDecimal cheapestPricePerPerson(
            List<OfferFormula> formulas, Map<Long, BigDecimal> prices) {
        BigDecimal cheapest = null;
        for (OfferFormula formula : formulas) {
            BigDecimal price = prices.get(formula.id());
            if (!formula.visible() || formula.capacity() == null || price == null) {
                continue;
            }
            int persons = formula.capacity() == SHARED_ROOM_CAPACITY ? 1 : formula.capacity();
            BigDecimal perPerson =
                    price.divide(BigDecimal.valueOf(persons), 0, RoundingMode.HALF_UP);
            if (cheapest == null || perPerson.compareTo(cheapest) < 0) {
                cheapest = perPerson;
            }
        }
        return cheapest;
    }

    /**
     * Option choisie pour une réservation du départ packageId. Vide si aucune option n'est envoyée
     * (app antérieures, départ sans option).
     *
     * @throws HotelOptionException.InvalidHotelOptionRequestException si l'option n'existe pas,
     *     n'appartient pas à ce départ ou est désactivée.
     */
    public Optional<ResolvedHotelOption> resolveForBooking(long packageId, Long hotelOptionId) {
        if (hotelOptionId == null) {
            return Optional.empty();
        }
        HotelOption option =
                hotelOptionRepository
                        .findById(hotelOptionId)
                        .filter(HotelOption::enabled)
                        .filter(candidate -> candidate.packageId() == packageId)
                        .orElseThrow(HotelOptionService::notOffered);
        Hotel medina = requireHotel(option.medinaHotelId(), HotelCity.MEDINA);
        Hotel mecca = requireHotel(option.meccaHotelId(), HotelCity.MECCA);
        return Optional.of(new ResolvedHotelOption(option, medina, mecca));
    }

    /**
     * Grille de prix des chambres (formulaId -> prix) d'une option active de ce départ, pour
     * l'affichage et la facturation (voir OfferFormulaService).
     *
     * @throws HotelOptionException.InvalidHotelOptionRequestException si l'option n'est pas
     *     proposée pour ce départ.
     */
    public Map<Long, BigDecimal> getPricesForBooking(long packageId, long hotelOptionId) {
        hotelOptionRepository
                .findById(hotelOptionId)
                .filter(HotelOption::enabled)
                .filter(candidate -> candidate.packageId() == packageId)
                .orElseThrow(HotelOptionService::notOffered);
        return hotelOptionRepository.findPrices(hotelOptionId);
    }

    /** Enregistre l'option choisie avec la réservation (rien sans option). */
    public void attachToPayment(long bookingPaymentId, Optional<ResolvedHotelOption> hotel) {
        hotel.ifPresent(
                resolved ->
                        hotelOptionRepository.insertBookingHotelOption(
                                bookingPaymentId,
                                resolved.option().id(),
                                resolved.medinaHotel().name(),
                                resolved.meccaHotel().name()));
    }

    /** Hôtels choisis par réservation, indexés par id de paiement (liste admin). */
    public Map<Long, String> getBookingHotelLabels() {
        return hotelOptionRepository.findBookingHotelLabels();
    }

    // --- Administration ---

    public List<HotelOption> getAllOptions() {
        return hotelOptionRepository.findAll();
    }

    /** Prix de toutes les options, indexés par option puis par carte. */
    public Map<Long, Map<Long, BigDecimal>> getAllPrices() {
        return hotelOptionRepository.findAllPrices();
    }

    public Map<Long, BigDecimal> getPrices(long hotelOptionId) {
        return hotelOptionRepository.findPrices(hotelOptionId);
    }

    @Transactional
    public HotelOption createOption(
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            Boolean enabled,
            Integer displayOrder,
            Map<Long, BigDecimal> prices) {
        if (packageId == null || medinaHotelId == null || meccaHotelId == null) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "Le départ et les deux hôtels sont requis");
        }
        validate(packageId, medinaHotelId, meccaHotelId, displayOrder);
        HotelOption created =
                hotelOptionRepository.insert(
                        packageId,
                        medinaHotelId,
                        meccaHotelId,
                        !Boolean.FALSE.equals(enabled),
                        displayOrder != null ? displayOrder : 0);
        applyPrices(created.id(), prices);
        return created;
    }

    /** Mise à jour partielle : seuls les champs fournis (non null) sont modifiés. */
    @Transactional
    public HotelOption updateOption(
            long id,
            Long packageId,
            Long medinaHotelId,
            Long meccaHotelId,
            Boolean enabled,
            Integer displayOrder,
            Map<Long, BigDecimal> prices) {
        validate(packageId, medinaHotelId, meccaHotelId, displayOrder);
        HotelOption updated =
                hotelOptionRepository
                        .update(id, packageId, medinaHotelId, meccaHotelId, enabled, displayOrder)
                        .orElseThrow(() -> notFound(id));
        applyPrices(id, prices);
        return updated;
    }

    public void deleteOption(long id) {
        if (!hotelOptionRepository.deleteById(id)) {
            throw notFound(id);
        }
    }

    /**
     * prices : id de carte -> prix (null = retirer le prix, la chambre n'est plus proposée avec
     * cette option). Seules les cartes listées changent ; une carte « contact » n'a pas de prix.
     */
    private void applyPrices(long hotelOptionId, Map<Long, BigDecimal> prices) {
        if (prices == null || prices.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, BigDecimal> entry : prices.entrySet()) {
            long formulaId = entry.getKey();
            BigDecimal price = entry.getValue();
            if (price == null) {
                hotelOptionRepository.deletePrice(hotelOptionId, formulaId);
                continue;
            }
            OfferFormula formula =
                    offerFormulaRepository
                            .findById(formulaId)
                            .orElseThrow(
                                    () ->
                                            new HotelOptionException
                                                    .InvalidHotelOptionRequestException(
                                                    "Chambre introuvable (id=" + formulaId + ")"));
            if (formula.action() == OfferFormulaAction.CONTACT) {
                throw new HotelOptionException.InvalidHotelOptionRequestException(
                        "Une carte « contact » n'a pas de prix");
            }
            if (price.signum() <= 0) {
                throw new HotelOptionException.InvalidHotelOptionRequestException(
                        "Le prix doit être supérieur à 0");
            }
            hotelOptionRepository.upsertPrice(hotelOptionId, formulaId, price);
        }
    }

    private void validate(
            Long packageId, Long medinaHotelId, Long meccaHotelId, Integer displayOrder) {
        if (packageId != null
                && promoPackageService.getAllPromoPackages().stream()
                        .map(PromoPackage::packageId)
                        .noneMatch(id -> id == packageId)) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "Ce départ n'est pas proposé dans l'offre (packageId=" + packageId + ")");
        }
        if (medinaHotelId != null) {
            requireHotel(medinaHotelId, HotelCity.MEDINA);
        }
        if (meccaHotelId != null) {
            requireHotel(meccaHotelId, HotelCity.MECCA);
        }
        if (displayOrder != null && displayOrder < 0) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "L'ordre d'affichage ne peut pas être négatif");
        }
    }

    private Hotel requireHotel(long hotelId, HotelCity city) {
        Hotel hotel =
                hotelRepository
                        .findById(hotelId)
                        .orElseThrow(
                                () ->
                                        new HotelOptionException.InvalidHotelOptionRequestException(
                                                "Hôtel introuvable (id=" + hotelId + ")"));
        if (hotel.city() != city) {
            throw new HotelOptionException.InvalidHotelOptionRequestException(
                    "L'hôtel "
                            + hotel.name()
                            + " n'est pas à "
                            + (city == HotelCity.MEDINA ? "Médine" : "La Mecque"));
        }
        return hotel;
    }

    private static HotelOptionException.InvalidHotelOptionRequestException notOffered() {
        return new HotelOptionException.InvalidHotelOptionRequestException(
                "Cette option d'hôtels n'est pas proposée pour ce départ");
    }

    private static HotelOptionException.HotelOptionNotFoundException notFound(long id) {
        return new HotelOptionException.HotelOptionNotFoundException(
                "Option d'hôtels introuvable (id=" + id + ")");
    }
}
