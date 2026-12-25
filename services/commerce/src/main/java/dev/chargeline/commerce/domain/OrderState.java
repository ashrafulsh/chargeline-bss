package dev.chargeline.commerce.domain;

public enum OrderState {
  DRAFT,
  ACKNOWLEDGED,
  REJECTED,
  HELD,
  IN_PROGRESS,
  COMPLETED,
  PARTIAL,
  FAILED,
  CANCELLED,
  ASSESSING_CANCELLATION,
  PENDING_CANCELLATION
}
