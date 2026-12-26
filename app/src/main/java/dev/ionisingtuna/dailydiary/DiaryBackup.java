package dev.ionisingtuna.dailydiary;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads the app's own v1 backup. File names are identifiers; nothing is extracted to disk. */
final class DiaryBackup {
    private static final int MAX_MANIFEST = 16 * 1024 * 1024;
    private static final int MAX_PHOTOS_BYTES = 512 * 1024 * 1024;
    private static final int MAX_PHOTO = 600_000;
    record Entry(long id, long journal, String date, String title, String body, String tags,
                 boolean favorite, long created, long updated) {}
    interface Sink {
        void journal(long id, String name);
        void entry(Entry entry);
        void photo(long entryId, byte[] jpeg);
    }

    static int restore(ZipInputStream zip, Sink sink) throws IOException, JSONException {
        ZipEntry manifest = zip.getNextEntry();
        if (manifest == null || !manifest.getName().equals("diary.json")) throw new IOException("Missing diary manifest");
        JSONObject contents = new JSONObject(new String(read(zip, MAX_MANIFEST), StandardCharsets.UTF_8));
        if (!"daily-diary-android".equals(contents.getString("format")) || contents.getInt("version") != 1) {
            throw new IOException("Unknown diary backup version");
        }
        JSONArray journals = contents.getJSONArray("journals");
        JSONArray entries = contents.getJSONArray("entries");
        Set<Long> journalIds = new HashSet<>(), entryIds = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < journals.length(); i++) {
            JSONObject journal = journals.getJSONObject(i);
            long id = journal.getLong("id");
            String name = journal.getString("name");
            if (id <= 0 || name.trim().isEmpty() || name.length() > 80 || !journalIds.add(id)
                    || !names.add(name.toLowerCase(Locale.ROOT))) throw new IOException("Invalid journal");
            sink.journal(id, name);
        }
        if (!journalIds.contains(1L)) throw new IOException("Missing default journal");
        Map<String, Long> photos = new HashMap<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            long id = entry.getLong("id"), journal = entry.getLong("journalId");
            String day = entry.getString("date"), title = entry.getString("title"), body = entry.getString("body");
            if (id <= 0 || !entryIds.add(id) || !journalIds.contains(journal) || !LocalDate.parse(day).toString().equals(day)
                    || title.length() > DiaryText.MAX_TITLE || body.length() > DiaryText.MAX_BODY) throw new IOException("Invalid entry");
            JSONArray tags = entry.getJSONArray("tags");
            if (tags.length() > DiaryText.MAX_TAGS) throw new IOException("Invalid tag count");
            StringBuilder tagText = new StringBuilder();
            for (int t = 0; t < tags.length(); t++) {
                String tag = tags.getString(t);
                if (tag.isEmpty() || tag.indexOf(',') >= 0 || tag.codePointCount(0, tag.length()) > 40) throw new IOException("Invalid tag");
                if (t > 0) tagText.append(", ");
                tagText.append(tag);
            }
            if (entry.has("photo")) {
                String key = "photos/" + id + ".jpg";
                if (!key.equals(entry.getString("photo"))) throw new IOException("Invalid photo reference");
                photos.put(key, id);
            }
            sink.entry(new Entry(id, journal, day, title, body, tagText.toString(), entry.getBoolean("favorite"),
                    Instant.parse(entry.getString("createdAt")).toEpochMilli(), Instant.parse(entry.getString("updatedAt")).toEpochMilli()));
        }
        int total = 0;
        ZipEntry next;
        while ((next = zip.getNextEntry()) != null) {
            Long id = photos.remove(next.getName());
            if (id == null) throw new IOException("Unexpected photo");
            byte[] jpeg = read(zip, MAX_PHOTO);
            total += jpeg.length;
            if (total > MAX_PHOTOS_BYTES || jpeg.length < 4 || (jpeg[0] & 255) != 255 || (jpeg[1] & 255) != 216
                    || (jpeg[jpeg.length - 2] & 255) != 255 || (jpeg[jpeg.length - 1] & 255) != 217) {
                throw new IOException("Invalid photo");
            }
            sink.photo(id, jpeg);
        }
        if (!photos.isEmpty()) throw new IOException("Missing diary photos");
        return entries.length();
    }

    private static byte[] read(ZipInputStream zip, int limit) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int size;
        while ((size = zip.read(buffer)) != -1) {
            if (bytes.size() + size > limit) throw new IOException("Backup file exceeds the restore limit");
            bytes.write(buffer, 0, size);
        }
        return bytes.toByteArray();
    }
}
