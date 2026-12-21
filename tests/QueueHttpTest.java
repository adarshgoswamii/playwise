import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Exercises the actual HTML form / POST boundary with a fresh loopback server. */
final class QueueHttpTest {
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private static final Pattern QUEUE_PLAY_FORM =
            Pattern.compile("<form[^>]*>[^<]*<input[^>]*name=\"token\" value=\"([^\"]+)\">"
                    + "<input[^>]*name=\"action\" value=\"queue-play\">"
                    + "<input[^>]*name=\"entry\" value=\"(\\d+)\">");

    public static void main(String[] args) throws Exception {
        var server = new ProcessBuilder("java", "-cp", "build", "PlayWise", "0")
                .redirectErrorStream(true).start();
        try (var output = new BufferedReader(new InputStreamReader(server.getInputStream()))) {
            String startup = output.readLine();
            check(startup != null && startup.startsWith("PlayWise listening on "), "Server startup: " + startup);
            URI url = URI.create(startup.substring("PlayWise listening on ".length()));

            String page = get(url);
            var first = form(page);
            String token = first[0];
            equal(post(url, "token=" + token + "&action=enqueue&track=1").statusCode(), 303);

            // Two queue entries. Process a click and then replay the original form.
            String oldForm = "token=" + token + "&action=queue-play&entry=" + first[1];
            equal(post(url, oldForm).statusCode(), 303);
            String nextEntry = form(get(url))[1];
            check(!nextEntry.equals(first[1]), "Expected a different queue head.");
            var stale = post(url, oldForm);
            equal(stale.statusCode(), 409);
            check(stale.body().contains("The queue has changed"), "Expected actionable conflict feedback.");
            equal(form(get(url))[1], nextEntry);

            // A new form can still consume the successor.
            equal(post(url, "token=" + token + "&action=queue-play&entry=" + nextEntry).statusCode(), 303);
            check(get(url).contains("Queue tracks from the library."), "Expected the queue to be empty.");
            equal(post(url, oldForm).statusCode(), 409);
            equal(post(url, "token=" + token + "&action=queue-play").statusCode(), 400);
            var playlistForm = Pattern.compile("name=\"action\" value=\"playlist-enqueue\">"
                    + "<input type=\"hidden\" name=\"playlist\" value=\"([0-9]+)\">"
                    + "<input type=\"hidden\" name=\"revision\" value=\"([0-9]+)\">").matcher(get(url));
            check(playlistForm.find(), "Missing queue playlist form.");
            String batch = "token=" + token + "&action=playlist-enqueue&playlist=" + playlistForm.group(1)
                    + "&revision=" + playlistForm.group(2);
            equal(post(url, batch).statusCode(), 303);
            equal(post(url, batch).statusCode(), 409);
            String queued = get(url);
            equal(queued.split("Remove queue entry ", -1).length - 1, 2);
            equal(post(url, "token=" + token + "&action=playlist-enqueue&playlist=1").statusCode(), 400);
            System.out.println("PlayWise queue HTTP regression passed.");
        } finally {
            server.destroy();
            if (!server.waitFor(5, TimeUnit.SECONDS)) server.destroyForcibly();
        }
    }

    private static String[] form(String html) {
        var match = QUEUE_PLAY_FORM.matcher(html);
        check(match.find(), "Queue play form was not present.");
        return new String[] { match.group(1), match.group(2) };
    }

    private static String get(URI url) throws Exception {
        var response = CLIENT.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).build(),
                HttpResponse.BodyHandlers.ofString());
        equal(response.statusCode(), 200);
        return response.body();
    }

    private static HttpResponse<String> post(URI url, String fields) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(url.resolve("actions")).timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(fields)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void equal(Object actual, Object expected) {
        check(java.util.Objects.equals(actual, expected), "Expected " + expected + ", received " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
