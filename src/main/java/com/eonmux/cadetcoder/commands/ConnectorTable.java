package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.ai.providers.DataRetentionControl.Promise;
import com.eonmux.cadetcoder.ai.providers.ProviderConnector;
import com.eonmux.cadetcoder.ai.providers.ProviderRegistry;
import com.eonmux.cadetcoder.config.AiConfig;
import com.eonmux.cadetcoder.ui.CommandUsage;
import com.eonmux.cadetcoder.ui.OutputFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * The tables of {@code models} with one row per connector: how many models each offers, and how
 * each is reached, how it is authenticated and what it does about retention.
 *
 * <p>Holds only the settings it reads; changes nothing it shows.</p>
 */
final class ConnectorTable {

    /** Stands in the Models column for a connector that would have answered but did not. */
    private static final String UNASKED = "-";

    /** The model settings: whether retention is asked to be refused, and how each is reached. */
    private final AiConfig ai;
    /** The models each connector offers. */
    private final ConnectorSupport       support;

    /** @param support the connectors and their models, under the model settings */
    ConnectorTable(ConnectorSupport support) {
        this.ai      = support.ai();
        this.support = support;
    }

    /**
     * The connectors with how many models each offers.
     *
     * @param registry the connectors
     */
    void printModelCounts(ProviderRegistry registry) {
        OutputFormatter.printHeader("Connectors (" + registry.all().size() + ")");
        // Rendered as a table so the columns are measured from the content. The fixed %-22s/%-26s
        // widths these listings used overflowed on every id or display name longer than the guess,
        // pushing that row's later columns out of line, and padded shorter rows with trailing spaces.
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Connector", "Name", "Models"});
        boolean anyUnasked = false;
        for (ProviderConnector c : registry.all()) {
            String count = modelCount(c);
            anyUnasked |= UNASKED.equals(count);
            rows.add(new String[] {c.getId(), c.getDisplayName(), count});
        }
        OutputFormatter.printTableWithHeader(rows);
        if (anyUnasked) {
            OutputFormatter.printInfo("\"" + UNASKED + "\" means the connector publishes its own "
                    + "model list rather than appearing in the catalogue, and did not answer: it "
                    + "may be unreachable, or need a credential. Run '" + CommandUsage.prefix()
                    + "models <connector>' to see what it says.");
        }
    }

    /**
     * How many models a connector offers, for the table.
     *
     * <h2>Why this is not the catalogue's count</h2>
     *
     * <p>models.dev does not list every provider a user can reach, and a gateway is exactly the kind
     * it misses. The column read the catalogue alone, so Command Code -- seventy-one models, every
     * one of them printed by {@code models commandcode} -- appeared in this table as {@code 0}. A
     * user looking at the row for their own active provider was told it served nothing. A connector
     * that would have answered but could not be reached is printed as a dash rather than as a zero,
     * because the two mean opposite things.</p>
     *
     * @param c the connector
     * @return the count, or {@link #UNASKED} when it could not be had cheaply
     */
    private String modelCount(ProviderConnector c) {
        int count = support.modelsWithoutThePlan(c).size();
        if (count > 0) {
            return String.valueOf(count);
        }
        return support.listsItsOwnModels(c) ? UNASKED : "0";
    }

    /**
     * The connector table.
     *
     * <h2>Why retention is a column</h2>
     *
     * <p>{@code ai.zeroDataRetention} is on unless it is turned off, and it can only be honoured by
     * a provider that offers a way to refuse retention. Without somewhere saying which providers
     * those are, a setting that reads as on everywhere would in fact be doing nothing on most of
     * this table -- a privacy guarantee believed rather than held, which is the worst version of
     * one. The column says where it bites.</p>
     *
     * <p>It distinguishes two strengths for the same reason. A provider that will not retain the
     * request and a provider that will merely not store it where the account can read it back are
     * not offering the same thing, and printing one word for both would tell the reader they had the
     * stronger of the two everywhere they had the weaker.</p>
     *
     * @param registry the connectors
     * @return the exit code
     */
    int printConnectors(ProviderRegistry registry) {
        OutputFormatter.printHeader("Connectors");
        boolean asked = ai.isZeroDataRetention();
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Connector", "Name", "Protocol", "Auth", "Retention", "Environment"});
        for (ProviderConnector c : registry.all()) {
            List<String> environment = ConnectorCredentials.credentialEnv(c);
            rows.add(new String[] {
                    c.getId(),
                    c.getDisplayName(),
                    c.protocolLabel(),
                    String.valueOf(c.getAuthScheme()),
                    asked ? retentionLabel(c) : retentionLabelWhileOff(c),
                    environment.isEmpty() ? "-" : String.join(",", environment)});
        }
        OutputFormatter.printTableWithHeader(rows);
        if (!asked) {
            OutputFormatter.printInfo("Zero data retention is turned off ("
                    + CommandUsage.prefix() + "config ai.zeroDataRetention true to ask for it).");
        } else if (anyNoStorage(registry)) {
            OutputFormatter.printInfo("\"no storage\" is weaker than \"zero retention\": the request"
                    + " is kept out of stored history, but operational logs the provider exposes no"
                    + " request-level control over are not covered. OpenAI arranges true zero"
                    + " retention per organisation, not per request.");
        }
        return 0;
    }

    /** Whether the table has a row the legend above needs to explain. */
    private static boolean anyNoStorage(ProviderRegistry registry) {
        return registry.all().stream()
                .anyMatch(c -> c.retentionControl().promise() == Promise.NO_STORAGE);
    }

    /**
     * What this connector does about retention while the user asks for zero retention.
     *
     * @param c the connector
     * @return a phrase for the table
     */
    static String retentionLabel(ProviderConnector c) {
        Promise promise = c.retentionControl().promise();
        if (promise == Promise.NONE) {
            return "provider default";
        }
        return promise == Promise.ZERO_RETENTION ? "zero retention" : "no storage";
    }

    /**
     * What this connector does about retention while zero retention is turned off.
     *
     * @param c the connector
     * @return a phrase for the table
     */
    static String retentionLabelWhileOff(ProviderConnector c) {
        return c.retentionControl().promise() == Promise.NONE
                ? "provider default" : "provider default (off)";
    }
}
