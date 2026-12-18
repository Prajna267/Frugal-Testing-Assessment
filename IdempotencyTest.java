
package com.frugaltesting;

import com.sun.net.httpserver.HttpServer;
import io.restassured.RestAssured;
import io.restassured.response.Response;

import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

import static io.restassured.RestAssured.given;

public class IdempotencyTest {

    private static final String TOKEN = "valid-test-token";
    private static final AtomicReference<String> savedKey =
            new AtomicReference<>("");
    private static final AtomicReference<String> savedBody =
            new AtomicReference<>("");

    public static String generateKey(String payload)
            throws Exception {

        String input = payload + Instant.now();

        MessageDigest md =
                MessageDigest.getInstance("SHA-256");

        byte[] hash = md.digest(
                input.getBytes(StandardCharsets.UTF_8));

        StringBuilder result = new StringBuilder();

        for (byte b : hash) {
            result.append(String.format("%02x", b));
        }

        return result.toString();
    }

    private static HttpServer startMockServer()
            throws Exception {

        HttpServer server =
                HttpServer.create(new InetSocketAddress(8081), 0);

        // POST: Create booking
        server.createContext("/booking", exchange -> {

            if ("POST".equals(exchange.getRequestMethod())) {

                String response =
                        "{\"bookingid\":101,\"message\":\"Booking created\"}";

                byte[] data = response.getBytes();

                exchange.getResponseHeaders()
                        .add("Content-Type", "application/json");

                exchange.sendResponseHeaders(201, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();

            } else {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
            }
        });

        // PUT: Update booking and validate authentication
        server.createContext("/booking/101", exchange -> {

            String authorization =
                    exchange.getRequestHeaders()
                            .getFirst("Authorization");

            String key =
                    exchange.getRequestHeaders()
                            .getFirst("X-Idempotency-Key");

            String body = new String(
                    exchange.getRequestBody().readAllBytes(),
                    StandardCharsets.UTF_8);

            // Authentication is checked before idempotency cache
            if (!("Bearer " + TOKEN).equals(authorization)) {

                byte[] data =
                        "{\"error\":\"Unauthorized\"}"
                                .getBytes();

                exchange.sendResponseHeaders(401, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();
                return;
            }

            if ("PUT".equals(exchange.getRequestMethod())) {

                savedKey.set(key);
                savedBody.set(body);

                byte[] data =
                        "{\"message\":\"Booking updated successfully\"}"
                                .getBytes();

                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
                exchange.close();

            } else {
                exchange.sendResponseHeaders(405, -1);
                exchange.close();
            }
        });

        server.start();

        System.out.println("Mock API server started on port 8081");

        return server;
    }

    public static void main(String[] args) throws Exception {

        HttpServer server = startMockServer();

        try {

            RestAssured.baseURI = "http://localhost:8081";

            System.out.println("\nQ2 API IDEMPOTENCY TEST STARTED");

            // STEP 1: POST booking
            System.out.println("\nSTEP 1: Creating booking");

            Response postResponse =
                    given()
                            .contentType("application/json")
                            .body("{\"firstname\":\"Prajna\",\"room\":\"101\"}")
                    .when()
                            .post("/booking");

            System.out.println("POST Status: "
                    + postResponse.statusCode());

            int bookingId =
                    postResponse.jsonPath().getInt("bookingid");

            System.out.println("Booking ID: " + bookingId);

            if (postResponse.statusCode() != 201) {
                throw new RuntimeException("POST failed");
            }

            // STEP 2: Generate dynamic idempotency key
            String updateBody =
                    "{\"firstname\":\"Prajna Updated\",\"room\":\"102\"}";

            String idempotencyKey =
                    generateKey(updateBody);

            System.out.println("\nSTEP 2: Generated SHA-256 Key");
            System.out.println(idempotencyKey);

            // STEP 3: First authenticated PUT
            System.out.println("\nSTEP 3: Sending authenticated PUT");

            long firstStart = System.nanoTime();

            Response firstPut =
                    given()
                            .header("Authorization", "Bearer " + TOKEN)
                            .header("X-Idempotency-Key", idempotencyKey)
                            .contentType("application/json")
                            .body(updateBody)
                    .when()
                            .put("/booking/" + bookingId);

            long firstEnd = System.nanoTime();

            System.out.println("First PUT Status: "
                    + firstPut.statusCode());

            if (firstPut.statusCode() != 200) {
                throw new RuntimeException("First PUT failed");
            }

            // STEP 4: Replay same PUT without authentication
            System.out.println(
                    "\nSTEP 4: Replaying same PUT without authentication");

            long replayStart = System.nanoTime();

            Response replay =
                    given()
                            .header("X-Idempotency-Key", idempotencyKey)
                            .contentType("application/json")
                            .body(updateBody)
                    .when()
                            .put("/booking/" + bookingId);

            long replayEnd = System.nanoTime();

            long replayDelay =
                    (replayStart - firstEnd) / 1_000_000;

            System.out.println("Replay Status: "
                    + replay.statusCode());

            System.out.println("Replay Delay: "
                    + replayDelay + " ms");

            System.out.println("\nSTEP 5: Security validation");

            if (replay.statusCode() == 401) {

                System.out.println(
                        "PASS: Unauthenticated replay rejected!");

            } else if (replay.statusCode() == 200) {

                System.out.println(
                        "HIGH RISK: Unauthenticated replay accepted!");

            } else {

                System.out.println(
                        "Unexpected response: "
                                + replay.statusCode());
            }

            if (replayDelay < 500) {
                System.out.println(
                        "PASS: Replay occurred within 500 ms");
            } else {
                System.out.println(
                        "FAIL: Replay exceeded 500 ms");
            }

            System.out.println("\nQ2 TEST COMPLETED");

        } finally {
            server.stop(0);
            System.out.println("Mock API server stopped.");
        }
    }
}
