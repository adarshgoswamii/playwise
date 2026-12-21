import java.util.List;
import java.util.Objects;

final class LibraryTest {
    public static void main(String[] args) {
        librarySearchAndDuplicates();
        playlistsAndTrackRemoval();
        queueAndHistory();
        staleQueueCommands();
        atomicPlaylistQueue();
        invalidInput();
        System.out.println("6 PlayWise library test groups passed.");
    }

    static void librarySearchAndDuplicates() {
        var library = new Library();
        var first = library.addTrack("Signal", "Zeta");
        var second = library.addTrack("Signal", "Beta");
        var third = library.addTrack("Afterglow", "Dunes");
        equal(library.search(" SIGNAL ", "title", false), List.of(first, second));
        equal(library.search("", "title", false), List.of(third, first, second));
        equal(library.search("", "artist", false), List.of(second, third, first));
        equal(library.search("dunes", "title", false), List.of(third));
        equal(library.search("missing", "title", false), List.of());
        library.toggleFavorite(second.id());
        equal(library.search("", "title", true), List.of(second));
        library.toggleFavorite(second.id());
        equal(library.search("", "title", true), List.of());
    }

    static void playlistsAndTrackRemoval() {
        var library = new Library();
        var track = library.addTrack("Signal", "Dunes");
        int playlist = library.createPlaylist("Quiet evening");
        rejects(() -> library.createPlaylist(" quiet EVENING "));
        library.addToPlaylist(playlist, track.id());
        library.addToPlaylist(playlist, track.id());
        equal(library.playlists().getFirst().tracks(), List.of(track));
        library.removeFromPlaylist(playlist, track.id());
        equal(library.playlists().getFirst().tracks(), List.of());
        library.addToPlaylist(playlist, track.id());
        library.enqueue(track.id());
        library.toggleFavorite(track.id());
        library.play(track.id());
        library.removeTrack(track.id());
        equal(library.playlists().getFirst().tracks(), List.of());
        equal(library.queue(), List.of());
        equal(library.isFavorite(track.id()), false);
        equal(library.history(), List.of(track));
        library.deletePlaylist(playlist);
        equal(library.playlists(), List.of());
    }

    static void queueAndHistory() {
        var library = new Library();
        var first = library.addTrack("Signal", "Dunes");
        var second = library.addTrack("Afterglow", "Dunes");
        rejects(() -> library.playNext(1));
        library.enqueue(first.id());
        library.enqueue(first.id());
        library.enqueue(second.id());
        int duplicateEntry = library.queue().get(1).id();
        library.removeQueued(duplicateEntry);
        rejects(() -> library.removeQueued(duplicateEntry));
        equal(library.queue().stream().map(Library.QueueEntry::track).toList(), List.of(first, second));
        equal(library.playNext(library.queue().getFirst().id()), first);
        equal(library.playNext(library.queue().getFirst().id()), second);
        library.play(first.id());
        equal(library.history(), List.of(first, second, first));
        equal(library.recentlyPlayed(), List.of(first, second));
        for (int i = 0; i < 25; i++) library.play(first.id());
        equal(library.history().size(), 20);
        equal(library.recentlyPlayed(), List.of(first));
    }

    static void staleQueueCommands() {
        var library = new Library();
        var first = library.addTrack("Signal", "Dunes");
        var second = library.addTrack("Afterglow", "Dunes");
        library.enqueue(first.id());
        library.enqueue(first.id());
        library.enqueue(second.id());
        int initialHead = library.queue().getFirst().id();

        // Same track, different queue entries: replay must not consume a duplicate.
        equal(library.playNext(initialHead), first);
        var remaining = library.queue();
        rejectsStale(() -> library.playNext(initialHead));
        equal(library.queue(), remaining);
        equal(library.history(), List.of(first));

        // A head removed from a different tab must not play its successor.
        int removedHead = remaining.getFirst().id();
        library.removeQueued(removedHead);
        rejectsStale(() -> library.playNext(removedHead));
        equal(library.queue().getFirst().track(), second);
        equal(library.history(), List.of(first));

        int finalHead = library.queue().getFirst().id();
        equal(library.playNext(finalHead), second);
        rejectsStale(() -> library.playNext(finalHead));
        equal(library.queue(), List.of());
        equal(library.history(), List.of(second, first));
    }

    private static void rejectsStale(Runnable action) {
        try {
            action.run();
        } catch (Library.StaleQueueEntryException expected) {
            return;
        }
        throw new AssertionError("Expected stale queue entry to be rejected.");
    }

    static void atomicPlaylistQueue() {
        var library = new Library();
        int id = library.createPlaylist("Evening");
        var first = library.addTrack("Afterglow", "Dunes");
        var second = library.addTrack("Signal", "Dunes");
        rejects(() -> library.enqueuePlaylist(id, 0));
        library.addToPlaylist(id, second.id());
        int stale = library.playlists().getFirst().revision();
        library.addToPlaylist(id, first.id());
        rejects(() -> library.enqueuePlaylist(id, stale));
        equal(library.queue(), List.of());

        int revision = library.playlists().getFirst().revision();
        for (int i = 0; i < 99; i++) library.enqueue(first.id());
        var original = library.queue();
        rejects(() -> library.enqueuePlaylist(id, revision));
        equal(library.queue(), original);
        library.removeQueued(original.getLast().id());
        equal(library.enqueuePlaylist(id, revision), 2);
        var full = library.queue();
        equal(full.size(), 100);
        equal(full.subList(0, 98), original.subList(0, 98));
        equal(full.get(98), new Library.QueueEntry(100, second));
        equal(full.get(99), new Library.QueueEntry(101, first));
        library.removeQueued(100);
        library.removeQueued(101);
        rejects(() -> library.enqueuePlaylist(id, revision));
        equal(library.queue().size(), 98);
        int fresh = library.playlists().getFirst().revision();
        library.removeTrack(second.id());
        rejects(() -> library.enqueuePlaylist(id, fresh));
        equal(library.enqueuePlaylist(id, library.playlists().getFirst().revision()), 1);
        equal(library.queue().getLast().track(), first);
    }

    static void invalidInput() {
        var library = new Library();
        rejects(() -> library.addTrack(" ", "Dunes"));
        rejects(() -> library.addTrack("Signal", "a".repeat(81)));
        rejects(() -> library.createPlaylist("name\u0000suffix"));
        rejects(() -> library.removeTrack(42));
        rejects(() -> library.removeQueued(-1));
        var track = library.addTrack("Signal", "Dunes");
        for (int i = 0; i < 100; i++) library.enqueue(track.id());
        rejects(() -> library.enqueue(track.id()));
        equal(library.queue().size(), 100);
    }

    private static void equal(Object actual, Object expected) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError("Expected " + expected + ", received " + actual);
        }
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected input to be rejected.");
    }
}
