package com.hoangluongtran0309.releaseflow.automation;

/**
 * What one action of a correction run delivers (ADR-0046, amended 2026-12-13, part 4): a
 * correction of a delivery the destination already holds, or a first delivery of the latest
 * revision to an action that was only ever skipped. It is recorded when the run is created, as
 * the delivery the action run names or does not.
 */
public enum DeliveryKind {

    /** Replaces what an earlier delivery left there, and shows the run's reason. */
    CORRECTION,
    /** Delivers the latest revision as any first delivery would, with no reason shown. */
    FIRST_DELIVERY
}
