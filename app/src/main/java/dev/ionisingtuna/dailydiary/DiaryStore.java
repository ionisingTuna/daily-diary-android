package dev.ionisingtuna.dailydiary;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.util.JsonWriter;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class DiaryStore extends SQLiteOpenHelper {
    record Journal(long id, String name) {}
    record Entry(long id, long journalId, String journalName, String day, String title,
                 String body, String tags, boolean favorite, boolean photo, long created, long updated) {}
    record Filter(long journal, String query, LocalDate date, boolean favorites, boolean anniversary) {}
    record Draft(long id, long journalId, LocalDate day, String title, String body, String tags,
                 boolean favorite, boolean removePhoto, byte[] photo) {}
    static final long DEFAULT_JOURNAL = 1;
    private static final String[] ENTRY_COLS = {"id", "journal_id", "journal_name", "day", "title", "body",
        "tags", "favorite", "has_photo", "created_ms", "updated_ms"};

    DiaryStore(Context context) {
        super(context.getApplicationContext(), "daily-diary.db", null, 1);
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onConfigure(SQLiteDatabase db) { db.setForeignKeyConstraintsEnabled(true); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE journal (id INTEGER PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE UNIQUE)");
        db.execSQL("INSERT INTO journal(id, name) VALUES (1, 'Personal')");
        db.execSQL("CREATE TABLE entry (id INTEGER PRIMARY KEY, journal_id INTEGER NOT NULL REFERENCES journal(id), " +
            "day TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, tags TEXT NOT NULL, favorite INTEGER NOT NULL, " +
            "created_ms INTEGER NOT NULL, updated_ms INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE photo (entry_id INTEGER PRIMARY KEY REFERENCES entry(id) ON DELETE CASCADE, jpeg BLOB NOT NULL)");
        db.execSQL("CREATE INDEX entry_day ON entry(day DESC, created_ms DESC)");
        db.execSQL("CREATE INDEX entry_journal_day ON entry(journal_id, day DESC, created_ms DESC)");
        db.execSQL("CREATE VIEW journal_entry AS SELECT entry.*, journal.name AS journal_name, " +
            "EXISTS (SELECT 1 FROM photo WHERE entry_id = entry.id) AS has_photo FROM entry JOIN journal ON journal.id = entry.journal_id");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Missing diary database migration");
    }

    List<Journal> journals() { return journals(getReadableDatabase()); }
    private List<Journal> journals(SQLiteDatabase db) {
        List<Journal> journals = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT id, name FROM journal ORDER BY name COLLATE NOCASE", null)) {
            while (c.moveToNext()) journals.add(new Journal(c.getLong(0), c.getString(1)));
        }
        return journals;
    }

    long createJournal(String name) {
        ContentValues values = new ContentValues();
        values.put("name", name.trim());
        return getWritableDatabase().insertOrThrow("journal", null, values);
    }

    void renameJournal(long id, String name) {
        ContentValues values = new ContentValues();
        values.put("name", name.trim());
        getWritableDatabase().update("journal", values, "id=?", new String[]{Long.toString(id)});
    }

    private record Where(String sql, String[] args) {}
    private static Where where(Filter f) {
        StringBuilder sql = new StringBuilder("1=1");
        List<String> args = new ArrayList<>();
        if (f.journal > 0) { sql.append(" AND journal_id=?"); args.add(Long.toString(f.journal)); }
        if (f.favorites) sql.append(" AND favorite=1");
        if (f.date != null) { sql.append(" AND day=?"); args.add(f.date.toString()); }
        if (f.anniversary) {
            LocalDate today = LocalDate.now();
            sql.append(" AND substr(day,6)=? AND day<?");
            args.add(today.toString().substring(5)); args.add(today.toString());
        }
        if (f.query != null && !f.query.isEmpty()) {
            String p = DiaryText.likePattern(f.query);
            sql.append(" AND (title LIKE ? ESCAPE '\\' OR body LIKE ? ESCAPE '\\' OR tags LIKE ? ESCAPE '\\')");
            args.add(p); args.add(p); args.add(p);
        }
        return new Where(sql.toString(), args.toArray(new String[0]));
    }

    Set<LocalDate> days(YearMonth month, long journal) {
        Set<LocalDate> days = new HashSet<>();
        String where = "day BETWEEN ? AND ?" + (journal > 0 ? " AND journal_id=?" : "");
        String lo = month.atDay(1).toString(), hi = month.atEndOfMonth().toString();
        String[] args = journal > 0 ? new String[]{lo, hi, Long.toString(journal)} : new String[]{lo, hi};
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT day FROM entry WHERE " + where, args)) {
            while (c.moveToNext()) days.add(LocalDate.parse(c.getString(0)));
        }
        return days;
    }

    List<Entry> entries(Filter filter, int limit) {
        Where w = where(filter);
        // A timeline only needs snippets; the editor fetches the full entry by ID.
        String[] cols = ENTRY_COLS.clone();
        cols[5] = "substr(body,1,260)";
        List<Entry> entries = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("journal_entry", cols, w.sql, w.args, null, null,
                "day DESC, created_ms DESC, id DESC", Integer.toString(limit))) {
            while (c.moveToNext()) entries.add(readEntry(c));
        }
        return entries;
    }

    Entry entry(long id) {
        try (Cursor c = getReadableDatabase().query("journal_entry", ENTRY_COLS, "id=?", new String[]{Long.toString(id)},
                null, null, null)) {
            return c.moveToFirst() ? readEntry(c) : null;
        }
    }

    private static Entry readEntry(Cursor c) {
        return new Entry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5),
            c.getString(6), c.getInt(7) != 0, c.getInt(8) != 0, c.getLong(9), c.getLong(10));
    }

    byte[] photo(long id) { return photo(getReadableDatabase(), id); }
    private static byte[] photo(SQLiteDatabase db, long id) {
        try (Cursor c = db.rawQuery("SELECT jpeg FROM photo WHERE entry_id=?", new String[]{Long.toString(id)})) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    void save(Draft d) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            ContentValues row = new ContentValues();
            row.put("journal_id", d.journalId); row.put("day", d.day.toString());
            row.put("title", d.title.trim()); row.put("body", d.body); row.put("tags", DiaryText.tags(d.tags));
            row.put("favorite", d.favorite ? 1 : 0); row.put("updated_ms", now);
            long id = d.id;
            if (id == 0) {
                row.put("created_ms", now);
                id = db.insertOrThrow("entry", null, row);
            } else if (db.update("entry", row, "id=?", new String[]{Long.toString(id)}) != 1) {
                throw new IllegalStateException("Entry no longer exists");
            }
            if (d.photo != null) {
                ContentValues image = new ContentValues();
                image.put("entry_id", id); image.put("jpeg", d.photo);
                db.insertWithOnConflict("photo", null, image, SQLiteDatabase.CONFLICT_REPLACE);
            } else if (d.removePhoto) db.delete("photo", "entry_id=?", new String[]{Long.toString(id)});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    void delete(long id) {
        try (SQLiteStatement stmt = getWritableDatabase().compileStatement("DELETE FROM entry WHERE id=?")) {
            stmt.bindLong(1, id);
            stmt.executeUpdateDelete();
        }
    }

    void export(OutputStream target) throws IOException {
        SQLiteDatabase db = getReadableDatabase();
        try (ZipOutputStream zip = new ZipOutputStream(target, StandardCharsets.UTF_8)) {
            db.beginTransactionNonExclusive();
            try {
                zip.putNextEntry(new ZipEntry("diary.json"));
                JsonWriter writer = new JsonWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
                writer.setIndent("  ");
                writer.beginObject().name("format").value("daily-diary-android").name("version").value(1)
                    .name("exportedAt").value(Instant.now().toString()).name("journals").beginArray();
                for (Journal journal : journals(db)) writer.beginObject().name("id").value(journal.id)
                    .name("name").value(journal.name).endObject();
                writer.endArray().name("entries").beginArray();
                try (Cursor c = db.query("journal_entry", ENTRY_COLS, null, null, null, null, "day DESC,id DESC")) {
                    while (c.moveToNext()) {
                        Entry e = readEntry(c);
                        writer.beginObject().name("id").value(e.id).name("journalId").value(e.journalId)
                            .name("date").value(e.day).name("title").value(e.title).name("body").value(e.body)
                            .name("tags").beginArray();
                        if (!e.tags.isEmpty()) for (String t : e.tags.split(", ")) writer.value(t);
                        writer.endArray().name("favorite").value(e.favorite).name("createdAt")
                            .value(Instant.ofEpochMilli(e.created).toString()).name("updatedAt")
                            .value(Instant.ofEpochMilli(e.updated).toString());
                        if (e.photo) writer.name("photo").value(photoPath(e.id));
                        writer.endObject();
                    }
                }
                writer.endArray().endObject(); writer.flush(); zip.closeEntry();
                try (Cursor ids = db.rawQuery("SELECT entry_id FROM photo ORDER BY entry_id", null)) {
                    while (ids.moveToNext()) {
                        long id = ids.getLong(0);
                        zip.putNextEntry(new ZipEntry(photoPath(id)));
                        zip.write(photo(db, id));
                        zip.closeEntry();
                    }
                }
                zip.finish();
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
    }

    boolean canRestore() {
        return emptyForRestore(getReadableDatabase());
    }

    private static boolean emptyForRestore(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT NOT EXISTS(SELECT 1 FROM entry) AND " +
                "(SELECT count(*) FROM journal) = 1 AND EXISTS(SELECT 1 FROM journal WHERE id=1 AND name='Personal')", null)) {
            return c.moveToFirst() && c.getInt(0) == 1;
        }
    }

    int restore(InputStream source) throws IOException, org.json.JSONException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try (ZipInputStream zip = new ZipInputStream(source, StandardCharsets.UTF_8)) {
            if (!emptyForRestore(db)) throw new IOException("This diary already has entries or custom journals");
            db.delete("journal", null, null);
            int count = DiaryBackup.restore(zip, new DiaryBackup.Sink() {
                @Override public void journal(long id, String name) {
                    ContentValues row = new ContentValues();
                    row.put("id", id); row.put("name", name);
                    db.insertOrThrow("journal", null, row);
                }
                @Override public void entry(DiaryBackup.Entry e) {
                    ContentValues row = new ContentValues();
                    row.put("id", e.id()); row.put("journal_id", e.journal()); row.put("day", e.date());
                    row.put("title", e.title()); row.put("body", e.body()); row.put("tags", e.tags());
                    row.put("favorite", e.favorite() ? 1 : 0); row.put("created_ms", e.created()); row.put("updated_ms", e.updated());
                    db.insertOrThrow("entry", null, row);
                }
                @Override public void photo(long id, byte[] jpeg) {
                    android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 1280 || bounds.outHeight > 1280
                            || !"image/jpeg".equals(bounds.outMimeType)) throw new IllegalArgumentException("Invalid diary photo");
                    ContentValues row = new ContentValues();
                    row.put("entry_id", id); row.put("jpeg", jpeg);
                    db.insertOrThrow("photo", null, row);
                }
            });
            db.setTransactionSuccessful();
            return count;
        } finally { db.endTransaction(); }
    }

    private static String photoPath(long id) { return "photos/" + id + ".jpg"; }
}
