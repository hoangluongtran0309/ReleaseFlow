package com.hoangluongtran0309.releaseflow.release;

import com.hoangluongtran0309.releaseflow.account.AppUserRole;
import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.translation.FixedTranslationRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A term a check found, offered to the glossary's own form (ADR-0049, amended 2027-01-01). The link
 * names the check and two positions, never words, so nobody can write one that fills the form with
 * words of their own. Nothing is added here: a person saves the form.
 */
@Service
public class TermCheckGlossaryOffers {

    private final ReleaseTermCheckRepository checkRepository;

    TermCheckGlossaryOffers(ReleaseTermCheckRepository checkRepository) {
        this.checkRepository = checkRepository;
    }

    /**
     * The form filled in from a check of the administrator's Organization, or empty when there is no
     * such check or position, when the term is not offered, and for a member, who has no form.
     */
    @Transactional(readOnly = true)
    public Optional<FixedTranslationRequest> find(ReleaseFlowPrincipal person, String check, String term, String form) {
        if (person.role() != AppUserRole.ADMIN) {
            return Optional.empty();
        }
        return id(check)
                .flatMap(checkId -> checkRepository.findByIdAndOrganizationId(checkId, person.organizationId()))
                .map(found -> found.view(false))
                .filter(found -> found.terms() != null)
                .flatMap(found -> at(found.terms(), term)
                        .flatMap(foundTerm -> at(foundTerm.forms(), form)
                                .filter(foundForm -> found.offers(foundTerm, foundForm))
                                .map(foundForm -> filled(found, foundTerm, foundForm))));
    }

    private static FixedTranslationRequest filled(TermCheckView check, TermCheckTerm term, TermCheckTerm.Form form) {
        FixedTranslationRequest request = new FixedTranslationRequest();
        request.setSourceLanguage(check.sourceLanguage());
        request.setTargetLanguage(check.language());
        request.setSourceTerm(term.term());
        request.setTargetTerm(form.form());
        return request;
    }

    private static Optional<UUID> id(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    private static <T> Optional<T> at(List<T> items, String position) {
        try {
            int index = Integer.parseInt(position);
            return index >= 0 && index < items.size() ? Optional.of(items.get(index)) : Optional.empty();
        } catch (NumberFormatException exception) {
            return Optional.empty();
        }
    }
}
