
package com.frugaltesting;

import com.microsoft.playwright.*;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;

import java.net.InetSocketAddress;
import java.nio.file.Paths;
import java.nio.file.Path;
import java.nio.file.Files;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.File;
import java.io.OutputStream;
import java.util.concurrent.*;

public class EcommerceTest {

    private static ScheduledExecutorService scheduler;
    private static ExecutorService serverExecutor;
    private static HttpServer server;

    public static void main(String[] args) {

        try {
            startMockServer();

            try (Playwright playwright = Playwright.create()) {

                Browser browser = playwright.chromium().launch(
                    new BrowserType.LaunchOptions()
                        .setHeadless(false)
                );

                Page page = browser.newPage();

                // Capture browser console messages
                page.onConsoleMessage(message ->
                    System.out.println(
                        "BROWSER CONSOLE [" +
                        message.type() + "]: " +
                        message.text()
                    )
                );

                // STEP 1: Intercept corrupted cart API response
                page.route("**/api/cart", route -> {

                    System.out.println("Cart API intercepted!");

                    System.out.println(
                        "Injecting corrupted response: quantity = 1.5"
                    );

                    route.fulfill(
                        new Route.FulfillOptions()
                            .setStatus(200)
                            .setContentType("application/json")
                            .setBody(
                                "{\"quantity\":1.5,\"price\":\"500\"}"
                            )
                    );
                });

                // STEP 2: Open local demo application
                page.navigate(
                    "http://127.0.0.1:8080/ecommerce.html"
                );

                System.out.println("Local demo page opened!");

                // STEP 3: Wait for asynchronous product loading
                page.waitForFunction(
                    "() => document.querySelector('#products .product') !== null",
                    null,
                    new Page.WaitForFunctionOptions()
                        .setTimeout(15000)
                );

                System.out.println(
                    "Products loaded successfully!"
                );

                // STEP 4: Visual regression comparison
                compareVisualBaseline(page);

                // STEP 5: Rapid double-click
                page.locator("#size").dblclick(
                    new Locator.DblclickOptions()
                        .setDelay(50)
                );

                page.waitForFunction(
                    "() => document.querySelector('#message')?.textContent.includes('Click count: 2')",
                    null,
                    new Page.WaitForFunctionOptions()
                        .setTimeout(3000)
                );

                String sizeMessage =
                    page.locator("#message").textContent();

                System.out.println(
                    "Double-click result: " + sizeMessage
                );

                // STEP 6: Add product with retry
                clickWithRetry(page, "#add");

                // STEP 7: Validate corrupted API response
                page.waitForFunction(
                    "() => document.querySelector('#cart-status')?.textContent.includes('validation failed')",
                    null,
                    new Page.WaitForFunctionOptions()
                        .setTimeout(5000)
                );

                String cartMessage =
                    page.locator("#cart-status").textContent();

                System.out.println(
                    "Cart validation result: " + cartMessage
                );

                if (cartMessage.contains("validation failed")) {

                    System.out.println(
                        "PASS: Corrupted API response rejected!"
                    );

                } else {

                    throw new RuntimeException(
                        "FAIL: Corrupted response was not rejected!"
                    );
                }

                System.out.println(
                    "Test completed successfully!"
                );

                browser.close();
            }

        } catch (Exception e) {

            e.printStackTrace();

        } finally {

            stopMockServer();
        }
    }

    // STEP 8: Asynchronous mock API server
    public static void startMockServer() throws Exception {

        scheduler =
            Executors.newScheduledThreadPool(2);

        serverExecutor =
            Executors.newFixedThreadPool(4);

        server = HttpServer.create(
            new InetSocketAddress("127.0.0.1", 8080),
            0
        );

        server.setExecutor(serverExecutor);

        // Serve the demo HTML page
        server.createContext("/ecommerce.html", exchange -> {

            try {

                Path htmlPath =
                    Paths.get("src/test-pages/ecommerce.html");

                byte[] html =
                    Files.readAllBytes(htmlPath);

                exchange.getResponseHeaders().set(
                    "Content-Type", "text/html; charset=UTF-8"
                );

                exchange.sendResponseHeaders(
                    200, html.length
                );

                try (OutputStream output =
                         exchange.getResponseBody()) {

                    output.write(html);
                }

            } catch (Exception e) {

                e.printStackTrace();
                exchange.close();
            }
        });

        // Product API with random asynchronous delay
        server.createContext("/api/products", exchange -> {

            System.out.println(
                "Product API intercepted by mock server!"
            );

            int delay =
                3000 + (int)(Math.random() * 3001);

            System.out.println(
                "Network delay: " + delay + " ms"
            );

            scheduler.schedule(() -> {

                try {

                    String response =
                        "{\"name\":\"Demo T-Shirt\",\"price\":500}";

                    byte[] data =
                        response.getBytes("UTF-8");

                    exchange.getResponseHeaders().set(
                        "Content-Type", "application/json"
                    );

                    exchange.sendResponseHeaders(
                        200, data.length
                    );

                    try (OutputStream output =
                             exchange.getResponseBody()) {

                        output.write(data);
                    }

                    System.out.println(
                        "Product API response sent!"
                    );

                } catch (Exception e) {

                    e.printStackTrace();
                    exchange.close();
                }

            }, delay, TimeUnit.MILLISECONDS);
        });

        server.start();

        System.out.println(
            "Mock API server started on port 8080"
        );
    }

    public static void stopMockServer() {

        if (server != null) {
            server.stop(0);
        }

        if (scheduler != null) {
            scheduler.shutdownNow();
        }

        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
    }

    // STEP 9: Retry mechanism
    public static void clickWithRetry(
        Page page, String selector
    ) {

        int failures = 0;
        int maxRetries = 3;
        int failureThreshold = 2;

        while (failures < maxRetries) {

            try {

                page.locator(selector).click(
                    new Locator.ClickOptions()
                        .setTimeout(3000)
                );

                System.out.println(
                    "Click successful: " + selector
                );

                return;

            } catch (PlaywrightException e) {

                failures++;

                System.out.println(
                    "Click attempt failed: " + failures
                );

                if (failures >= failureThreshold) {

                    System.out.println(
                        "CIRCUIT BREAKER OPEN: Too many failures!"
                    );

                    throw e;
                }

                System.out.println(
                    "Retrying with fresh locator..."
                );
            }
        }
    }

    // STEP 10: Visual regression comparison
    public static void compareVisualBaseline(Page page) {

        try {

            Path folder = Paths.get("target");

            Files.createDirectories(folder);

            File baseline =
                folder.resolve("baseline.png").toFile();

            File current =
                folder.resolve("current.png").toFile();

            page.screenshot(
                new Page.ScreenshotOptions()
                    .setPath(current.toPath())
                    .setFullPage(true)
            );

            System.out.println(
                "Screenshot captured!"
            );

            if (!baseline.exists()) {

                Files.copy(
                    current.toPath(),
                    baseline.toPath()
                );

                System.out.println(
                    "Baseline screenshot created!"
                );

                return;
            }

            BufferedImage expected =
                ImageIO.read(baseline);

            BufferedImage actual =
                ImageIO.read(current);

            if (expected.getWidth() != actual.getWidth()
                || expected.getHeight() != actual.getHeight()) {

                throw new RuntimeException(
                    "FAIL: Screenshot dimensions changed!"
                );
            }

            int differences = 0;

            for (int y = 0; y < expected.getHeight(); y++) {

                for (int x = 0; x < expected.getWidth(); x++) {

                    if (expected.getRGB(x, y)
                        != actual.getRGB(x, y)) {

                        differences++;
                    }
                }
            }

            if (differences == 0) {

                System.out.println(
                    "PASS: Visual comparison successful!"
                );

            } else {

                throw new RuntimeException(
                    "FAIL: Visual differences detected: "
                    + differences
                );
            }

        } catch (Exception e) {

            throw new RuntimeException(
                "Visual regression test failed", e
            );
        }
    }
}
