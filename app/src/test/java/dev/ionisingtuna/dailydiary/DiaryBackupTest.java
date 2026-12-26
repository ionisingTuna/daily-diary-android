package dev.ionisingtuna.dailydiary;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class DiaryBackupTest {
    private static final String MANIFEST = """
        {"format":"daily-diary-android","version":1,
         "journals":[{"id":1,"name":"Personal"},{"id":2,"name":"Trips"}],
         "entries":[{"id":8,"journalId":2,"date":"2026-12-26","title":"Café","body":"A memory",
             "tags":["Berlin","Winter"],"favorite":true,"createdAt":"2026-12-26T07:00:00Z",
             "updatedAt":"2026-12-26T08:00:00Z","photo":"photos/8.jpg"}]}
        """;
    private static final byte[] JPEG_MARKERS = {(byte) 255, (byte) 216, (byte) 255, (byte) 217};

    @Test public void copiesJournalEntryMetadataAndPhotoReference() throws Exception {
        Readback out = new Readback();
        assertEquals(1, restore(MANIFEST, "photos/8.jpg", JPEG_MARKERS, out));
        assertEquals(List.of("1 Personal", "2 Trips"), out.names);
        DiaryBackup.Entry e = out.entries.get(0);
        assertEquals(8L, e.id());
        assertEquals(2L, e.journal());
        assertEquals("Berlin, Winter", e.tags());
        assertEquals("Café", e.title());
        assertTrue(e.favorite());
        assertTrue(e.created() < e.updated());
        assertEquals(List.of(8L), out.photos);
    }

    @Test public void missingAndUnexpectedPhotosAreRejected() {
        assertThrows(IOException.class, () -> restore(MANIFEST, null, null, new Readback()));
        assertThrows(IOException.class, () -> restore(MANIFEST, "photos/9.jpg", JPEG_MARKERS, new Readback()));
    }

    @Test public void wrongVersionAndInvalidEntryReferenceAreRejected() {
        assertThrows(IOException.class, () -> restore(MANIFEST.replace("\"version\":1", "\"version\":2"), null, null, new Readback()));
        assertThrows(IOException.class, () -> restore(MANIFEST.replace("\"journalId\":2", "\"journalId\":3"), null, null, new Readback()));
    }

    @Test public void invalidAndOversizedPhotosAreRejected() {
        assertThrows(IOException.class, () -> restore(MANIFEST, "photos/8.jpg", new byte[3], new Readback()));
        assertThrows(IOException.class, () -> restore(MANIFEST, "photos/8.jpg", new byte[600_001], new Readback()));
    }

    private static int restore(String json, String photo, byte[] image, Readback sink) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("diary.json"));
            zip.write(json.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (photo != null) {
                zip.putNextEntry(new ZipEntry(photo));
                zip.write(image);
                zip.closeEntry();
            }
        }
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            return DiaryBackup.restore(input, sink);
        }
    }

    private static class Readback implements DiaryBackup.Sink {
        final List<String> names = new ArrayList<>();
        final List<DiaryBackup.Entry> entries = new ArrayList<>();
        final List<Long> photos = new ArrayList<>();
        @Override public void journal(long id, String name) { names.add(id + " " + name); }
        @Override public void entry(DiaryBackup.Entry entry) { entries.add(entry); }
        @Override public void photo(long entryId, byte[] jpeg) { photos.add(entryId); }
    }
}
