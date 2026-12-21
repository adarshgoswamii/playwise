# PlayWise

PlayWise is a Java playlist manager for organizing track metadata and exploring data structures in a working application. The browser talks to the actual Java library through server-rendered HTML forms. Playback records a simulated event for a track. It does not stream audio.

## Run

From the repository root, use OpenJDK 21 with the compiler and HTTP server modules available.

```sh
./dev.sh test
./dev.sh run
```

Open `http://127.0.0.1:3002/`. Pass an optional port as `./dev.sh run 3012`. There are no external application dependencies. The app binds to loopback and initializes sample tracks on each start. Changes live in the server process and reset on restart.

Search by title or artist. Sort by title or artist and switch on the favorites filter. Add a track to the catalog, create a playlist and insert it. Queue a track and use **Play next** to add it to playback history. A stale or replayed Play next form receives HTTP 409 rather than consuming the new head of the queue. The expected queue-entry ID detects changes even when the same track is queued twice. Remove a catalog track to remove it from playlists and the queue. Historical events retain the original metadata.

For a quick demo, queue **Clear Water**, then select **Play next**. The queued track moves to recent history. Add a second track with the same title to see how the library keeps the two records distinct.

## Queue a whole playlist

Choose **Queue playlist** on **Late night focus** to append Night Train and Clear Water after the existing queue in one request. The 100-entry limit applies to the whole batch. If only one slot is free, neither track is added. Free a slot and retry. A playlist edit or successful batch submission invalidates older forms for that playlist. Replaying one returns HTTP 409, while a freshly rendered form allows intentional repeats.

The library checks capacity and resolves every track before appending. The single request handler keeps validation and insertion together. A concurrent deployment would need a lock or transaction covering both steps.

## Data structures

| Operation | Structure | Cost |
| --- | --- | --- |
| Look up track or favorite | HashMap and HashSet | Expected O(1) |
| Insert into title index | TreeMap, a balanced red-black tree | O(log n) key comparisons |
| Display in title order or search a substring | In-order index traversal | O(n) visits plus text matching |
| Display k matches in artist order | List sort | O(k log k) comparisons after search |
| Add or remove playlist member | LinkedHashSet | Expected O(1) and insertion order retained |
| Delete a track | Title index, playlists, and playback queue | O(log n + p + q) expected for p playlists and q queued entries |
| Queue a playlist of k tracks | LinkedHashSet traversal and ArrayDeque append | Expected amortized O(k) time and O(k) staging space |
| Enqueue or play next | ArrayDeque FIFO | Amortized O(1) |
| Record a playback event | ArrayDeque as bounded LIFO | Amortized O(1) |
| Remove queue entry by ID | ArrayDeque scan | O(q) |

Duplicate title and artist metadata is legal. Track IDs distinguish entries, including repeated tracks in the queue. The 20-event history supports a deduplicated recent list of up to five tracks.

## Verification

`./dev.sh test` compiles the server and runs the Java library tests and a loopback HTTP regression for stale queue submissions. The tests cover ordering, substring search, duplicate titles, favorites, playlists, queue order/removal, history, catalog cleanup, limits and invalid input.

With the server running and Playwright available to Node:

```sh
CHROMIUM_PATH=/usr/bin/chromium node --test tests/browser.cjs
```

The browser test modifies the running sample library. Run it against a fresh instance. The test covers the form lifecycle, keyboard entry, narrow and wide layouts, invalid form token rejection, and playing queued items.

## Deployment scope

This is a single-user, in-memory Java server for local demonstrations. Public multi-user hosting would require session isolation, durable storage and a Java-capable host.

MIT. See [LICENSE](LICENSE).
