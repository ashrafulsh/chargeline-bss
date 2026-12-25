package dev.chargeline.sandbox.application;

public class NoAnswerInTime extends RuntimeException {

  private static final long serialVersionUID = 1L;

  NoAnswerInTime() {
    super("The network gives no answer in time.");
  }
}
