package com.example.support;

import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;

public class DatabaseAvailableCondition implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        String dbUrl = System.getProperty("datasources.default.url", "jdbc:postgresql://localhost:5432/mmo_platform");
        String host;
        int port;

        try {
            String stripped = dbUrl.startsWith("jdbc:") ? dbUrl.substring("jdbc:".length()) : dbUrl;
            URI uri = URI.create(stripped);
            host = (uri.getHost() != null && !uri.getHost().isBlank()) ? uri.getHost() : "localhost";
            port = (uri.getPort() > 0) ? uri.getPort() : 5432;
        } catch (IllegalArgumentException e) {
            return ConditionEvaluationResult.disabled("Skipping integration test: invalid JDBC URL '" + dbUrl + "': " + e.getMessage());
        }

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 300);
            return ConditionEvaluationResult.enabled("Database is reachable at " + host + ":" + port);
        } catch (Exception e) {
            return ConditionEvaluationResult.disabled(
                    "Skipping integration test: PostgreSQL database is not reachable at " + host + ":" + port +
                    ". Start the k3d cluster with scripts/run-e2e.sh to run full cluster integration tests."
            );
        }
    }
}
