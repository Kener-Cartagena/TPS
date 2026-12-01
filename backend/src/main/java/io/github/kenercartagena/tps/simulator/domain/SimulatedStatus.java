package io.github.kenercartagena.tps.simulator.domain;

/** Status of a payment at the simulated provider. */
public enum SimulatedStatus {

    /** Still being processed; the next call decides. */
    PENDING,
    /** Paid to the beneficiary. Final. */
    APPROVED,
    /** Refused for a business reason. Final. */
    DECLINED,
    /** The request was refused: never processed. Final. */
    FAILED
}
