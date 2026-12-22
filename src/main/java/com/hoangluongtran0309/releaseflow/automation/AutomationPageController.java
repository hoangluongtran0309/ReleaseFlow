package com.hoangluongtran0309.releaseflow.automation;

import com.hoangluongtran0309.releaseflow.account.ReleaseFlowPrincipal;
import com.hoangluongtran0309.releaseflow.audience.AudienceService;
import com.hoangluongtran0309.releaseflow.audience.ReleaseLanguageService;
import com.hoangluongtran0309.releaseflow.configuration.LocalizedException;
import com.hoangluongtran0309.releaseflow.configuration.UiNotice;
import com.hoangluongtran0309.releaseflow.project.ProjectService;
import com.hoangluongtran0309.releaseflow.release.ReleaseAccess;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

// Administrator only, by URL rule.
@Controller
public class AutomationPageController {

    private static final String FORM = "ruleForm";
    private static final String SECRET_VIEW = "automation-webhook-secret";
    private static final int BLANK_ACTION_ROWS = 3;

    private final AutomationRuleService ruleService;
    private final AutomationRunService runService;
    private final AudienceService audienceService;
    private final ReleaseLanguageService releaseLanguageService;
    private final ProjectService projectService;
    private final ReleaseAccess releaseAccess;
    private final AutomationCorrectionService correctionService;

    AutomationPageController(
            AutomationRuleService ruleService,
            AutomationRunService runService,
            AudienceService audienceService,
            ReleaseLanguageService releaseLanguageService,
            ProjectService projectService,
            ReleaseAccess releaseAccess,
            AutomationCorrectionService correctionService
    ) {
        this.ruleService = ruleService;
        this.runService = runService;
        this.audienceService = audienceService;
        this.releaseLanguageService = releaseLanguageService;
        this.projectService = projectService;
        this.releaseAccess = releaseAccess;
        this.correctionService = correctionService;
    }

    @GetMapping("/automation")
    String automation(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @RequestParam(defaultValue = "0") int page,
            Model model
    ) {
        return render(principal, null, page, model);
    }

    @GetMapping("/automation/new")
    String newRule(@AuthenticationPrincipal ReleaseFlowPrincipal principal, Model model) {
        return render(principal, null, 0, model);
    }

    @GetMapping("/automation/{ruleId}")
    String rule(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            Model model
    ) {
        return render(principal, ruleService.get(principal.organizationId(), ruleId), 0, model);
    }

    @PostMapping("/automation")
    String create(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @Valid @ModelAttribute(FORM) AutomationRuleRequest request,
            BindingResult bindingResult,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        if (bindingResult.hasErrors()) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            return render(principal, null, 0, model);
        }
        return save(principal, null, request, bindingResult, model, response, redirect,
                () -> ruleService.create(principal, request));
    }

    @PostMapping("/automation/{ruleId}")
    String update(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            @Valid @ModelAttribute(FORM) AutomationRuleRequest request,
            BindingResult bindingResult,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        if (bindingResult.hasErrors()) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            return render(principal, ruleService.get(principal.organizationId(), ruleId), 0, model);
        }
        return save(principal, ruleId, request, bindingResult, model, response, redirect,
                () -> ruleService.update(principal, ruleId, request));
    }

    /**
     * A new secret for a rule another system calls. It is shown on its own page, once,
     * because ReleaseFlow cannot show it again.
     */
    @PostMapping("/automation/{ruleId}/webhook-secret/rotate")
    String rotateWebhookSecret(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        return save(principal, ruleId, null, null, model, response, redirect,
                () -> ruleService.rotateWebhookSecret(principal, ruleId));
    }

    /** Answers what a schedule would do next, without keeping anything. */
    @PostMapping("/automation/cron-preview")
    String previewCron(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @Valid @ModelAttribute("cronPreviewForm") CronPreviewRequest request,
            BindingResult bindingResult,
            Model model,
            HttpServletResponse response
    ) {
        if (bindingResult.hasErrors()) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            return render(principal, null, 0, model);
        }
        try {
            model.addAttribute(
                    "cronPreview", ruleService.previewCron(request.getCronExpression(), request.getCronTimeZone()));
        } catch (AutomationActionInvalidException exception) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            exception.field().ifPresentOrElse(
                    field -> bindingResult.rejectValue(field, exception.messageKey(), exception.arguments(), null),
                    () -> bindingResult.reject(exception.messageKey(), exception.arguments(), null));
        }
        return render(principal, null, 0, model);
    }

    @PostMapping("/automation/{ruleId}/enable")
    String enable(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        return act(principal, model, response, redirect, "ui.automation.enabled",
                () -> ruleService.enable(principal, ruleId));
    }

    @PostMapping("/automation/{ruleId}/disable")
    String disable(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        return act(principal, model, response, redirect, "ui.automation.disabled",
                () -> ruleService.disable(principal, ruleId));
    }

    @PostMapping("/automation/{ruleId}/archive")
    String archive(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        return act(principal, model, response, redirect, "ui.automation.archived", () -> {
            ruleService.archive(principal, ruleId);
            return null;
        });
    }

    /**
     * Runs a rule by hand. The request ID travels with the form, so submitting the same
     * page twice is the same run rather than a second delivery.
     */
    @PostMapping("/automation/{ruleId}/execute")
    String execute(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            @Valid @ModelAttribute ExecuteRuleRequest request,
            BindingResult bindingResult,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        if (bindingResult.hasErrors()) {
            return renderWithError(principal, HttpStatus.BAD_REQUEST, UiNotice.error("validation.release.required"), model, response);
        }
        return act(principal, model, response, redirect, "ui.automation.executed",
                () -> runService.execute(principal, ruleId, request));
    }

    /**
     * The correction form (ADR-0046, part 5): choose a published release, then see each of the
     * rule's actions, offered or with the reason it is not, and the reason pre-filled from the
     * revisions the picked destinations have not received.
     */
    @GetMapping("/automation/{ruleId}/corrections")
    String correctionForm(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            @RequestParam(required = false) UUID releaseId,
            Model model,
            HttpServletResponse response
    ) {
        CorrectionRequest request = new CorrectionRequest();
        request.setReleaseId(releaseId);
        request.setRequestId(UUID.randomUUID());
        if (releaseId == null) {
            return renderCorrection(principal, ruleId, request, null, model);
        }
        try {
            CorrectionOffer offer = correctionService.offer(principal, ruleId, releaseId);
            request.setReason(offer.suggestedReason());
            request.setRuleActionIds(offer.items().stream()
                    .filter(CorrectionOffer.Item::picked)
                    .map(CorrectionOffer.Item::ruleActionId)
                    .toList());
            return renderCorrection(principal, ruleId, request, offer, model);
        } catch (AutomationConflictException exception) {
            response.setStatus(HttpStatus.CONFLICT.value());
            model.addAttribute(UiNotice.PAGE_ATTRIBUTE, UiNotice.error(exception));
            request.setReleaseId(null);
            return renderCorrection(principal, ruleId, request, null, model);
        }
    }

    /** Starts the correction run; the request ID in the form makes a second submit the same run. */
    @PostMapping("/automation/{ruleId}/corrections")
    String correct(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID ruleId,
            @Valid @ModelAttribute("correctionRequest") CorrectionRequest request,
            BindingResult bindingResult,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        HttpStatus status = HttpStatus.BAD_REQUEST;
        if (!bindingResult.hasErrors()) {
            try {
                correctionService.start(principal, ruleId, request);
                UiNotice.flash(redirect, UiNotice.success("ui.automation.correctionQueued"));
                return "redirect:/automation";
            } catch (AutomationConflictException exception) {
                status = HttpStatus.CONFLICT;
                bindingResult.reject(exception.messageKey(), exception.arguments(), null);
            } catch (AutomationActionInvalidException exception) {
                bindingResult.reject(exception.messageKey(), exception.arguments(), null);
            }
        }
        response.setStatus(status.value());
        CorrectionOffer offer = null;
        try {
            offer = request.getReleaseId() == null ? null
                    : correctionService.offer(principal, ruleId, request.getReleaseId());
        } catch (AutomationConflictException exception) {
            model.addAttribute(UiNotice.PAGE_ATTRIBUTE, UiNotice.error(exception));
        }
        return renderCorrection(principal, ruleId, request, offer, model);
    }

    private String renderCorrection(
            ReleaseFlowPrincipal principal,
            UUID ruleId,
            CorrectionRequest request,
            CorrectionOffer offer,
            Model model
    ) {
        AutomationRuleView rule = ruleService.get(principal.organizationId(), ruleId);
        model.addAttribute("rule", rule);
        model.addAttribute("releases", releaseAccess.published(principal.organizationId()).stream()
                .filter(release -> rule.projectId() == null || rule.projectId().equals(release.projectId()))
                .toList());
        model.addAttribute("offer", offer);
        model.addAttribute("reasonLanguage", offer == null ? null : offer.items().stream()
                .filter(CorrectionOffer.Item::picked)
                .map(CorrectionOffer.Item::language)
                .findFirst()
                .orElse(null));
        model.addAttribute("correctionRequest", request);
        return "automation-correction";
    }

    @PostMapping("/automation/runs/{runId}/retry")
    String retry(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID runId,
            @ModelAttribute RetryRunRequest request,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        return act(principal, model, response, redirect, "ui.automation.retried",
                () -> runService.retry(principal, runId, request.isConfirmUnknown()));
    }

    @PostMapping("/automation/runs/{runId}/cancel")
    String cancel(
            @AuthenticationPrincipal ReleaseFlowPrincipal principal,
            @PathVariable UUID runId,
            RedirectAttributes redirect,
            Model model,
            HttpServletResponse response
    ) {
        // The notice says what this call did: a stale form on a run with nothing left changes nothing.
        return act(principal, model, response, redirect, () -> runService.cancel(principal, runId),
                cancellation -> cancellation.cancelled() ? "ui.automation.cancelled" : "ui.automation.nothingToCancel");
    }

    /**
     * Writes a rule and, when that minted a webhook secret, shows it instead of going
     * back to the list. Every other save simply returns to the list.
     */
    private String save(
            ReleaseFlowPrincipal principal,
            UUID ruleId,
            AutomationRuleRequest form,
            BindingResult bindingResult,
            Model model,
            HttpServletResponse response,
            RedirectAttributes redirect,
            Supplier<AutomationRuleView> action
    ) {
        final AutomationRuleView rule;
        try {
            rule = action.get();
        } catch (AutomationConflictException exception) {
            return renderRejected(principal, ruleId, HttpStatus.CONFLICT, exception, exception.field(),
                    OptionalInt.empty(), form, bindingResult, model, response);
        } catch (AutomationActionInvalidException exception) {
            return renderRejected(principal, ruleId, HttpStatus.BAD_REQUEST, exception, exception.field(),
                    exception.actionPosition(), form, bindingResult, model, response);
        }
        if (rule.webhookSecret() == null) {
            UiNotice.flash(redirect, UiNotice.success("ui.automation.saved"));
            return "redirect:/automation";
        }
        response.setHeader("Cache-Control", CacheControl.noStore().getHeaderValue());
        model.addAttribute("rule", rule);
        return SECRET_VIEW;
    }

    /**
     * A rule the service refused, shown on its form: under the field the failure is about,
     * which for an action is that action's row, or above the form when it is about the
     * rule as a whole. A save with no form, such as a new webhook secret, says it above
     * the page.
     */
    private String renderRejected(
            ReleaseFlowPrincipal principal,
            UUID ruleId,
            HttpStatus status,
            LocalizedException failure,
            Optional<String> field,
            OptionalInt actionPosition,
            AutomationRuleRequest form,
            BindingResult bindingResult,
            Model model,
            HttpServletResponse response
    ) {
        if (bindingResult == null) {
            return renderWithError(principal, status, UiNotice.error(failure), model, response);
        }
        response.setStatus(status.value());
        if (field.isPresent()) {
            String path = actionPosition.isPresent()
                    ? "actions[" + form.formRow(actionPosition.getAsInt()) + "]." + field.get()
                    : field.get();
            bindingResult.rejectValue(path, failure.messageKey(), failure.arguments(), null);
        } else {
            bindingResult.reject(failure.messageKey(), failure.arguments(), null);
        }
        AutomationRuleView editing = ruleId == null ? null : ruleService.get(principal.organizationId(), ruleId);
        return render(principal, editing, 0, model);
    }

    private String act(
            ReleaseFlowPrincipal principal,
            Model model,
            HttpServletResponse response,
            RedirectAttributes redirect,
            String noticeKey,
            Supplier<?> action
    ) {
        return act(principal, model, response, redirect, action, ignored -> noticeKey);
    }

    // As above, with the notice chosen from what the action answered.
    private <T> String act(
            ReleaseFlowPrincipal principal,
            Model model,
            HttpServletResponse response,
            RedirectAttributes redirect,
            Supplier<T> action,
            Function<T, String> noticeKey
    ) {
        T result;
        try {
            result = action.get();
        } catch (AutomationConflictException exception) {
            return renderWithError(principal, HttpStatus.CONFLICT, UiNotice.error(exception), model, response);
        } catch (AutomationActionInvalidException exception) {
            return renderWithError(principal, HttpStatus.BAD_REQUEST, UiNotice.error(exception), model, response);
        }
        UiNotice.flash(redirect, UiNotice.success(noticeKey.apply(result)));
        return "redirect:/automation";
    }

    private String render(ReleaseFlowPrincipal principal, AutomationRuleView editing, int page, Model model) {
        UUID organizationId = principal.organizationId();
        model.addAttribute("rules", ruleService.list(organizationId));
        model.addAttribute("runs", runService.list(organizationId, Math.max(0, page), AutomationRunPage.DEFAULT_SIZE));
        model.addAttribute("audiences", audienceService.list(organizationId));
        model.addAttribute("languages", releaseLanguageService.targetLanguages(organizationId));
        model.addAttribute("projects", projectService.list(organizationId));
        model.addAttribute("releases", releaseAccess.published(organizationId));
        // A correction is a run's trigger only; no rule is written with it.
        model.addAttribute("triggers", Arrays.stream(TriggerType.values()).filter(TriggerType::isRuleTrigger).toList());
        model.addAttribute("actionTypes", ActionType.values());
        model.addAttribute("editing", editing);
        model.addAttribute("requestId", UUID.randomUUID());
        if (!model.containsAttribute("cronPreviewForm")) {
            model.addAttribute("cronPreviewForm", new CronPreviewRequest());
        }
        if (!model.containsAttribute(FORM)) {
            model.addAttribute(FORM, form(editing));
        }
        return "automation";
    }

    // The form always offers a few empty rows, so an action can be added without a script.
    private AutomationRuleRequest form(AutomationRuleView editing) {
        AutomationRuleRequest request = new AutomationRuleRequest();
        if (editing != null) {
            request.setName(editing.name());
            request.setTriggerType(editing.triggerType());
            request.setProjectId(editing.projectId());
            request.setReleaseId(editing.triggerReleaseId());
            request.setCronExpression(editing.cronExpression());
            request.setCronTimeZone(editing.cronTimeZone());
            request.setDaysBefore(editing.reminderDaysBefore());
            editing.actions().forEach(action -> {
                AutomationActionRequest row = new AutomationActionRequest();
                row.setId(action.id());
                row.setActionType(action.actionType());
                row.setAudienceId(action.audienceId());
                row.setLanguage(action.language());
                row.setRecipients(action.recipients());
                row.setParentPageId(action.parentPageId());
                row.setSiteUrl(action.siteUrl());
                row.setEmail(action.email());
                row.setSpaceId(action.spaceId());
                row.setSubdomain(action.subdomain());
                row.setClientId(action.clientId());
                row.setSectionId(action.sectionId());
                row.setUserSegmentId(action.userSegmentId());
                request.getActions().add(row);
            });
        }
        for (int row = 0; row < BLANK_ACTION_ROWS; row++) {
            request.getActions().add(new AutomationActionRequest());
        }
        return request;
    }

    private String renderWithError(
            ReleaseFlowPrincipal principal,
            HttpStatus status,
            UiNotice notice,
            Model model,
            HttpServletResponse response
    ) {
        response.setStatus(status.value());
        model.addAttribute(UiNotice.PAGE_ATTRIBUTE, notice);
        return render(principal, null, 0, model);
    }
}
