import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PlayWise {
    private final Library library = new Library();
    private final String formToken = HexFormat.of().formatHex(new SecureRandom().generateSeed(24));
    private final byte[] stylesheet;

    private PlayWise() throws IOException {
        stylesheet = Files.readAllBytes(Path.of("web", "styles.css"));
        var opening = library.addTrack("Night Train", "Paper Signals");
        var second = library.addTrack("Clear Water", "North Arcade");
        var third = library.addTrack("Glasshouse", "Mira Lane");
        library.addTrack("Low Tide", "Paper Signals");
        library.addTrack("Open Roads", "East of Station");
        int playlist = library.createPlaylist("Late night focus");
        library.addToPlaylist(playlist, opening.id());
        library.addToPlaylist(playlist, second.id());
        library.toggleFavorite(opening.id());
        library.enqueue(third.id());
    }

    public static void main(String[] args) throws IOException {
        int port = args.length == 0 ? 3002 : Integer.parseInt(args[0]);
        var app = new PlayWise();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", app::handle);
        server.start();
        System.out.printf("PlayWise listening on http://127.0.0.1:%d/%n", server.getAddress().getPort());
    }

    // Handle requests serially with the JDK default executor so each mutation and page render sees a consistent library.
    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'none'; style-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
            String host = exchange.getRequestHeaders().getFirst("Host");
            String port = ":" + exchange.getLocalAddress().getPort();
            if (!(("127.0.0.1" + port).equals(host) || ("localhost" + port).equals(host))) {
                send(exchange, 400, "text/plain", bytes("Use the local PlayWise address."));
                return;
            }

            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (method.equals("GET") && path.equals("/styles.css")) {
                send(exchange, 200, "text/css", stylesheet);
            } else if (method.equals("GET") && path.equals("/")) {
                try {
                    page(exchange, 200, parameters(exchange.getRequestURI().getRawQuery()), "");
                } catch (IllegalArgumentException error) {
                    page(exchange, 400, Map.of(), "The search parameters are invalid.");
                }
            } else if (method.equals("POST") && path.equals("/actions")) {
                apply(exchange);
            } else {
                send(exchange, 404, "text/plain", bytes("Page not found."));
            }
        }
    }

    private void apply(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (!"application/x-www-form-urlencoded".equals(contentType)) {
            send(exchange, 400, "text/plain", bytes("Invalid form submission."));
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(4097);
        if (body.length > 4096) {
            send(exchange, 400, "text/plain", bytes("Invalid form submission."));
            return;
        }
        Map<String, String> fields;
        try {
            fields = parameters(new String(body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException error) {
            send(exchange, 400, "text/plain", bytes("Invalid form submission."));
            return;
        }
        if (!formToken.equals(fields.get("token"))) {
            send(exchange, 403, "text/plain", bytes("Reload PlayWise before submitting this form."));
            return;
        }
        try {
            String notice = switch (field(fields, "action")) {
                case "track-add" -> {
                    library.addTrack(field(fields, "title"), field(fields, "artist"));
                    yield "Track added to the library.";
                }
                case "track-remove" -> {
                    library.removeTrack(number(fields, "track"));
                    yield "Track removed from the library, playlists and queue.";
                }
                case "play" -> "Playback recorded for " + library.play(number(fields, "track")).title() + ".";
                case "enqueue" -> {
                    library.enqueue(number(fields, "track"));
                    yield "Track added to the queue.";
                }
                case "queue-remove" -> {
                    library.removeQueued(number(fields, "entry"));
                    yield "Queue entry removed.";
                }
                case "queue-play" -> "Playback recorded for " + library.playNext(number(fields, "entry")).title() + ".";
                case "favorite" -> {
                    int track = number(fields, "track");
                    library.toggleFavorite(track);
                    yield library.isFavorite(track) ? "Added to favorites." : "Removed from favorites.";
                }
                case "playlist-create" -> {
                    library.createPlaylist(field(fields, "name"));
                    yield "Playlist created.";
                }
                case "playlist-add" -> {
                    library.addToPlaylist(number(fields, "playlist"), number(fields, "track"));
                    yield "Track is in the playlist.";
                }
                case "playlist-remove" -> {
                    library.removeFromPlaylist(number(fields, "playlist"), number(fields, "track"));
                    yield "Track removed from playlist.";
                }
                case "playlist-enqueue" -> {
                    int count = library.enqueuePlaylist(number(fields, "playlist"), number(fields, "revision"));
                    yield count == 1 ? "Queued 1 track." : "Queued " + count + " tracks.";
                }
                case "playlist-delete" -> {
                    library.deletePlaylist(number(fields, "playlist"));
                    yield "Playlist deleted.";
                }
                default -> throw new IllegalArgumentException("Unknown library action.");
            };
            exchange.getResponseHeaders().set("Location", "/?notice=" +
                    java.net.URLEncoder.encode(notice, StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(303, -1);
        } catch (Library.StaleQueueEntryException | Library.PlaylistConflictException error) {
            page(exchange, 409, Map.of(), error.getMessage());
        } catch (IllegalArgumentException error) {
            String message = error instanceof NumberFormatException ? "Select a valid item." : error.getMessage();
            page(exchange, 400, Map.of(), message);
        }
    }

    private void page(HttpExchange exchange, int status, Map<String, String> query, String error)
            throws IOException {
        var search = field(query, "q");
        if (search.length() > 80) search = search.substring(0, 80);
        boolean artistSort = field(query, "sort").equals("artist");
        boolean favorites = field(query, "favorites").equals("yes");
        var tracks = library.search(search, artistSort ? "artist" : "title", favorites);
        var playlists = library.playlists();
        var allTracks = library.search("", "title", false);
        String feedback = error.isEmpty()
                ? "<p role=\"status\">" + html(field(query, "notice")) + "</p>"
                : "<p role=\"alert\" class=\"error\">" + html(error) + "</p>";
        String page = """
                <!doctype html>
                <html lang="en">
                <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>PlayWise | Playlist manager</title>
                  <meta name="description" content="Organize a track library, playlists, favorites and a playback queue.">
                  <link rel="stylesheet" href="/styles.css">
                </head>
                <body>
                <a class="skip" href="#main">Skip to library</a>
                <header><div class="shell brand"><a href="/">PlayWise</a><nav aria-label="Main">
                  <a href="#library">Library</a><a href="#playlists">Playlists</a><a href="#queue">Queue</a>
                </nav></div></header>
                <main class="shell" id="main">
                  <h1>Playlist manager</h1>
                  <p class="lede">Build playlists and organize your listening queue with sample tracks. Playback events are simulated.</p>
                  %s
                  <div class="workspace">
                    <div>
                      <section id="library"><h2>Library</h2>
                        <form class="filters" action="/" method="get">
                          <label>Search tracks<input type="search" name="q" maxlength="80" value="%s" placeholder="Track or artist"></label>
                          <label>Sort by<select name="sort"><option value="title">Title</option><option value="artist"%s>Artist</option></select></label>
                          <label class="check"><input type="checkbox" name="favorites" value="yes"%s> Favorites only</label>
                          <button>Apply filters</button>
                        </form>
                        %s
                        <details><summary>Add a track</summary>
                          %s</details>
                      </section>
                      <section id="playlists"><h2>Playlists</h2>
                        %s
                        %s
                      </section>
                    </div>
                    <aside>
                      <section id="queue"><h2>Queue</h2>%s</section>
                      <section><h2>Recently played</h2>%s
                        <details><summary>Full playback history</summary>%s</details>
                      </section>
                    </aside>
                  </div>
                </main>
                </body></html>
                """.formatted(feedback, html(search), artistSort ? " selected" : "", favorites ? " checked" : "",
                        tracks(tracks), form("track-add", """
                        <label>Track title<input name="title" maxlength="80" required></label>
                        <label>Artist<input name="artist" maxlength="80" required></label>
                        <button>Add track</button>
                        """, "editor"), playlists(playlists, allTracks), form("playlist-create", """
                        <label>Playlist name<input name="name" maxlength="80" required></label>
                        <button>Create playlist</button>
                        """, "editor"), queue(), history(library.recentlyPlayed()), history(library.history()));
        send(exchange, status, "text/html", bytes(page));
    }

    private String tracks(List<Library.Track> tracks) {
        if (tracks.isEmpty()) return "<p class=\"empty\">No tracks match these filters.</p>";
        var markup = new StringBuilder("<ul class=\"rows\">");
        for (var track : tracks) {
            String title = html(track.title());
            markup.append("<li><div>").append(trackLabel(track)).append("</div><div class=\"row-actions\">")
                    .append(trackAction("play", track.id(), "Play", "Record playback of " + title))
                    .append(trackAction("enqueue", track.id(), "Queue", "Queue " + title))
                    .append(trackAction("favorite", track.id(), library.isFavorite(track.id()) ? "Unfavorite" : "Favorite",
                            (library.isFavorite(track.id()) ? "Unfavorite " : "Favorite ") + title))
                    .append(trackAction("track-remove", track.id(), "Remove", "Remove " + title + " from library"))
                    .append("</div></li>");
        }
        return markup.append("</ul>").toString();
    }

    private String playlists(List<Library.Playlist> playlists, List<Library.Track> tracks) {
        if (playlists.isEmpty()) return "<p class=\"empty\">Create a playlist to group your tracks.</p>";
        var markup = new StringBuilder();
        for (var playlist : playlists) {
            markup.append("<article class=\"playlist\"><h3>").append(html(playlist.name())).append("</h3>");
            if (playlist.tracks().isEmpty()) markup.append("<p class=\"empty\">This playlist is empty.</p>");
            else {
                markup.append("<ul class=\"rows\">");
                for (var track : playlist.tracks()) {
                    markup.append("<li><div>").append(trackLabel(track)).append("</div>")
                            .append(form("playlist-remove",
                                    hidden("playlist", playlist.id()) + hidden("track", track.id()) +
                                    "<button aria-label=\"Remove " + html(track.title()) +
                                    " from playlist\">Remove</button>", "inline")).append("</li>");
                }
                markup.append("</ul>").append(form("playlist-enqueue",
                        hidden("playlist", playlist.id()) + hidden("revision", playlist.revision()) +
                        "<button aria-label=\"Queue playlist " + html(playlist.name()) + "\">Queue playlist</button>",
                        "inline"));
            }
            if (!tracks.isEmpty()) {
                var options = new StringBuilder();
                for (var track : tracks) {
                    options.append("<option value=\"").append(track.id()).append("\">")
                            .append(html(track.title())).append(" · ").append(html(track.artist())).append("</option>");
                }
                markup.append(form("playlist-add", hidden("playlist", playlist.id()) +
                        "<label>Track to add<select name=\"track\">" + options + "</select></label><button>Add to playlist</button>", "editor"));
            }
            markup.append(form("playlist-delete", hidden("playlist", playlist.id()) +
                    "<button aria-label=\"Delete playlist " + html(playlist.name()) + "\">Delete playlist</button>",
                    "inline")).append("</article>");
        }
        return markup.toString();
    }

    private String queue() {
        var queue = library.queue();
        if (queue.isEmpty()) return "<p class=\"empty\">Queue tracks from the library.</p>";
        var markup = new StringBuilder("<ol class=\"queue\">");
        for (int index = 0; index < queue.size(); index++) {
            markup.append("<li><div>").append(trackLabel(queue.get(index).track())).append("</div>")
                    .append(form("queue-remove", hidden("entry", queue.get(index).id()) +
                            "<button aria-label=\"Remove queue entry " + (index + 1) + "\">Remove</button>", "inline"))
                    .append("</li>");
        }
        return markup.append("</ol>").append(form("queue-play", hidden("entry", queue.getFirst().id()) + "<button>Play next</button>", "inline")).toString();
    }

    private static String history(List<Library.Track> history) {
        if (history.isEmpty()) return "<p class=\"empty\">No playback recorded yet.</p>";
        var markup = new StringBuilder("<ol class=\"history\">");
        for (var track : history) markup.append("<li>").append(trackLabel(track)).append("</li>");
        return markup.append("</ol>").toString();
    }

    private static String trackLabel(Library.Track track) {
        return "<strong>" + html(track.title()) + "</strong><span class=\"artist\">" + html(track.artist()) + "</span>";
    }

    private String trackAction(String action, int track, String label, String ariaLabel) {
        return form(action, hidden("track", track) + "<button aria-label=\"" + ariaLabel + "\">" + label + "</button>", "inline");
    }

    private String form(String action, String fields, String layout) {
        return "<form action=\"/actions\" method=\"post\" class=\"" + layout +
                "\"><input type=\"hidden\" name=\"token\" value=\"" + formToken +
                "\"><input type=\"hidden\" name=\"action\" value=\"" + action + "\">" + fields + "</form>";
    }

    private static String hidden(String name, int value) {
        return "<input type=\"hidden\" name=\"" + name + "\" value=\"" + value + "\">";
    }

    private static Map<String, String> parameters(String data) {
        var result = new LinkedHashMap<String, String>();
        if (data == null || data.isEmpty()) return result;
        if (data.length() > 4096) throw new IllegalArgumentException("Submission too large.");
        for (String item : data.split("&")) {
            String[] pair = item.split("=", 2);
            result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }

    private static int number(Map<String, String> fields, String key) {
        return Integer.parseInt(field(fields, key));
    }

    private static String field(Map<String, String> fields, String key) {
        return fields.getOrDefault(key, "");
    }

    private static String html(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange exchange, int status, String mime, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", mime + "; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
