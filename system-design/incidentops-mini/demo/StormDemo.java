import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plays the part of a monitoring tool on a very bad day. Needs no libraries: java StormDemo.java <url> */
public class StormDemo {

    private static final int ALERTS = 200;
    private static final int RETRIES = 50;
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0] : "http://localhost:8081";
        waitUntilUp(base);

        // A fresh service name per run, so an incident left open by an earlier run cannot blur the result.
        String run = Long.toString(System.currentTimeMillis(), 36);
        List<Callable<String>> calls = new ArrayList<>();
        for (int i = 0; i < ALERTS; i++) {
            int n = i;
            calls.add(() -> send(base, run, n));
        }
        // The first 50 are sent a second time, while the storm is still going, like a client that timed out.
        for (int i = 0; i < RETRIES; i++) {
            int n = i;
            calls.add(() -> send(base, run, n));
        }

        Map<String, Integer> outcomes = new TreeMap<>();
        String incidentId = "";
        try (ExecutorService pool = Executors.newFixedThreadPool(32)) {
            for (Future<String> answer : pool.invokeAll(calls)) {
                String body = answer.get();
                outcomes.merge(field(body, "outcome"), 1, Integer::sum);
                incidentId = field(body, "incidentId");
            }
        }

        String detail = get(base + "/api/incidents/" + incidentId);
        System.out.println("Requests sent:       " + calls.size());
        System.out.println("Outcomes:            " + outcomes);
        System.out.println("Incident " + incidentId + " counted: " + field(detail, "alertCount") + " alerts");

        boolean ok = outcomes.equals(Map.of("OPENED_INCIDENT", 1, "JOINED_INCIDENT", ALERTS - 1,
                "DUPLICATE_DELIVERY", RETRIES)) && field(detail, "alertCount").equals("" + ALERTS);
        System.out.println(ok ? "PASS: one problem, one incident" : "FAIL: Storm Guard did not hold");
        System.exit(ok ? 0 : 1);
    }

    private static String send(String base, String run, int n) throws Exception {
        String json = """
                {"source":"storm-demo","externalId":"%s-%d","service":"checkout-%s",
                 "alertType":"high-error-rate","severity":2,"message":"Checkout error rate is high"}
                """.formatted(run, n, run);
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/api/alerts"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() >= 300) {
            throw new IllegalStateException("HTTP " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    private static String get(String url) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private static void waitUntilUp(String base) throws Exception {
        for (int i = 0; i < 30; i++) {
            try {
                if (get(base + "/actuator/health").contains("UP")) {
                    return;
                }
            } catch (java.io.IOException notYet) {
                // The app container starts a few seconds before Spring is ready to answer.
            }
            Thread.sleep(1000);
        }
        throw new IllegalStateException("The app did not answer at " + base);
    }

    // Good enough for our own small, known JSON. Real client code should use a JSON library.
    private static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\":\"?([^\",}]+)").matcher(json);
        return m.find() ? m.group(1) : "missing";
    }
}
