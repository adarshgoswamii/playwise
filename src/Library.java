import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

final class Library {
    record Track(int id, String title, String artist) {}
    record QueueEntry(int id, Track track) {}
    record Playlist(int id, String name, int revision, List<Track> tracks) {}
    private record TitleKey(String normalized, int id) {}

    private static final Comparator<TitleKey> TITLE_ORDER =
            Comparator.comparing(TitleKey::normalized).thenComparingInt(TitleKey::id);
    private static final Comparator<Track> ARTIST_ORDER =
            Comparator.comparing((Track track) -> normalize(track.artist()))
                    .thenComparing(track -> normalize(track.title()))
                    .thenComparingInt(Track::id);

    private static final class PlaylistEntries {
        final String name;
        int revision;
        final Set<Integer> ids = new LinkedHashSet<>();

        PlaylistEntries(String name) {
            this.name = name;
        }
    }

    private final Map<Integer, Track> tracks = new HashMap<>();
    private final Map<TitleKey, Track> titles = new TreeMap<>(TITLE_ORDER);
    private final Map<Integer, PlaylistEntries> playlists = new LinkedHashMap<>();
    private final Set<Integer> favorites = new HashSet<>();
    private final Deque<QueueEntry> queue = new ArrayDeque<>();
    private final Deque<Track> history = new ArrayDeque<>();
    private static final int QUEUE_LIMIT = 100;
    private static final int HISTORY_LIMIT = 20;
    private int nextTrack = 1;
    private int nextPlaylist = 1;
    private int nextQueueEntry = 1;

    Track addTrack(String title, String artist) {
        Track track = new Track(nextTrack, label(title), label(artist));
        nextTrack++;
        tracks.put(track.id(), track);
        titles.put(titleKey(track), track);
        return track;
    }

    void removeTrack(int id) {
        Track track = track(id);
        tracks.remove(id);
        titles.remove(titleKey(track));
        favorites.remove(id);
        queue.removeIf(entry -> entry.track().id() == id);
        playlists.values().forEach(entries -> {
            if (entries.ids.remove(id)) entries.revision++;
        });
    }

    List<Track> search(String query, String sort, boolean favoritesOnly) {
        String term = normalize(query.strip());
        var matches = new ArrayList<Track>();
        for (Track track : titles.values()) {
            if ((!favoritesOnly || favorites.contains(track.id())) &&
                    (normalize(track.title()).contains(term) || normalize(track.artist()).contains(term))) {
                matches.add(track);
            }
        }
        if (sort.equals("artist")) matches.sort(ARTIST_ORDER);
        return List.copyOf(matches);
    }

    int createPlaylist(String name) {
        String cleaned = label(name);
        if (playlists.values().stream().anyMatch(playlist -> playlist.name.equalsIgnoreCase(cleaned))) {
            throw new IllegalArgumentException("A playlist with that name already exists.");
        }
        int id = nextPlaylist++;
        playlists.put(id, new PlaylistEntries(cleaned));
        return id;
    }

    void deletePlaylist(int id) {
        playlist(id);
        playlists.remove(id);
    }

    void addToPlaylist(int playlist, int track) {
        track(track);
        var entries = playlist(playlist);
        if (entries.ids.add(track)) entries.revision++;
    }

    void removeFromPlaylist(int playlist, int track) {
        var entries = playlist(playlist);
        if (entries.ids.remove(track)) entries.revision++;
    }

    List<Playlist> playlists() {
        return playlists.entrySet().stream()
                .map(entry -> new Playlist(entry.getKey(), entry.getValue().name, entry.getValue().revision,
                        entry.getValue().ids.stream().map(tracks::get).toList()))
                .toList();
    }

    void toggleFavorite(int id) {
        track(id);
        if (!favorites.add(id)) favorites.remove(id);
    }

    boolean isFavorite(int id) {
        return favorites.contains(id);
    }

    void enqueue(int id) {
        Track track = track(id);
        if (queue.size() >= QUEUE_LIMIT) throw new IllegalArgumentException("The queue holds up to 100 entries.");
        queue.addLast(new QueueEntry(nextQueueEntry++, track));
    }

    static final class PlaylistConflictException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        PlaylistConflictException(String message) {
            super(message);
        }
    }

    int enqueuePlaylist(int id, int expectedRevision) {
        var entries = playlist(id);
        if (entries.revision != expectedRevision) {
            throw new PlaylistConflictException("This playlist changed or was already queued. Review it and try again.");
        }
        int count = entries.ids.size();
        if (count == 0) throw new IllegalArgumentException("The playlist is empty.");
        int remaining = QUEUE_LIMIT - queue.size();
        if (count > remaining) {
            throw new PlaylistConflictException("Playlist needs " + count + " slots. Available: " + remaining
                    + ". No tracks were added.");
        }
        // Validate the entire batch before mutating the deque or allocating entry IDs.
        // The serial request handler prevents concurrent writes between these steps.
        var batch = entries.ids.stream().map(this::track).toList();
        for (Track track : batch) queue.addLast(new QueueEntry(nextQueueEntry++, track));
        entries.revision++;
        return count;
    }

    void removeQueued(int entryId) {
        if (!queue.removeIf(entry -> entry.id() == entryId)) {
            throw new IllegalArgumentException("That queue entry no longer exists.");
        }
    }

    List<QueueEntry> queue() {
        return List.copyOf(queue);
    }

    static final class StaleQueueEntryException extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        StaleQueueEntryException() {
            super("The queue has changed. Check the next track before playing it.");
        }
    }

    // A form's expected entry ID identifies the observed head, not just its track.
    // Under PlayWise's serial request handler, this check and mutation are atomic.
    Track playNext(int expectedEntryId) {
        QueueEntry head = queue.peekFirst();
        if (head == null || head.id() != expectedEntryId) throw new StaleQueueEntryException();
        Track track = play(head.track().id());
        queue.removeFirst();
        return track;
    }

    Track play(int id) {
        Track track = track(id);
        history.push(track);
        if (history.size() > HISTORY_LIMIT) history.removeLast();
        return track;
    }

    List<Track> history() {
        return List.copyOf(history);
    }

    List<Track> recentlyPlayed() {
        var seen = new HashSet<Integer>();
        return history.stream().filter(track -> seen.add(track.id())).limit(5).toList();
    }

    private Track track(int id) {
        Track track = tracks.get(id);
        if (track == null) throw new IllegalArgumentException("That track no longer exists.");
        return track;
    }

    private PlaylistEntries playlist(int id) {
        PlaylistEntries playlist = playlists.get(id);
        if (playlist == null) throw new IllegalArgumentException("That playlist no longer exists.");
        return playlist;
    }

    private static TitleKey titleKey(Track track) {
        return new TitleKey(normalize(track.title()), track.id());
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static String label(String value) {
        String label = value.strip();
        if (label.isEmpty() || label.length() > 80 || label.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a name between 1 and 80 characters without control characters.");
        }
        return label;
    }
}
