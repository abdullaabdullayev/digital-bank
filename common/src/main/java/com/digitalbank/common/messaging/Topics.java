package com.digitalbank.common.messaging;

/**
 * Kafka topic names shared by producers and consumers. Topics are created explicitly by the
 * services (broker auto-creation is disabled), each with a matching dead-letter topic.
 */
public final class Topics {

    /** transfer-service -> account-service: debit, credit and refund commands. Key: account id. */
    public static final String TRANSFER_COMMANDS = "transfer.commands";

    /** account-service -> transfer-service: the outcome of each command. Key: transfer id. */
    public static final String TRANSFER_EVENTS = "transfer.events";

    /**
     * transfer-service -> anyone interested (notification-service): a transfer reached its final
     * state. Key: transfer id. Unlike the saga topics this is a public domain event.
     */
    public static final String TRANSFER_LIFECYCLE = "transfer.lifecycle";

    /** Suffix Spring Kafka's dead-letter publishing uses by default for records that keep failing. */
    public static final String DLT_SUFFIX = "-dlt";

    public static final int PARTITIONS = 3;

    private Topics() {
    }
}
