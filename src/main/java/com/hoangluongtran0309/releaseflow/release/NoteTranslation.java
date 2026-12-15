package com.hoangluongtran0309.releaseflow.release;

/**
 * Where translating a published note again stands (ADR-0046, amended 2026-12-13): {@code READY}
 * when every text the note uses has an answer under today's key, otherwise {@code FAILED} when a
 * job for a missing text failed, {@code PENDING} while one waits, and {@code NONE} when nothing has
 * been sent for them yet.
 */
public enum NoteTranslation {
    NONE,
    PENDING,
    FAILED,
    READY
}
