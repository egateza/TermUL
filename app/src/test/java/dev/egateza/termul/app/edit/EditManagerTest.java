package dev.egateza.termul.app.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.egateza.termul.core.config.EditorConfig;
import dev.egateza.termul.core.config.ValidationHooks;
import dev.egateza.termul.sftp.SftpFixture;
import dev.egateza.termul.sftp.SftpLinks;
import dev.egateza.termul.sftp.edit.EditCache;
import dev.egateza.termul.sftp.edit.RemoteEditSession.State;
import dev.egateza.termul.sftp.edit.SudoWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Alur Fase 4 tanpa UI: buka → "editor" (langsung keluar) → ubah file lokal → auto-upload → tutup. */
@EnabledOnOs(OS.WINDOWS)
class EditManagerTest {

    @TempDir
    Path tmp;

    private SftpFixture fx;
    private ExecutorService sshOps;
    private EditManager edits;
    private SftpLinks links;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SftpFixture(tmp);
        sshOps = Executors.newVirtualThreadPerTaskExecutor();
        var fakeEditor = new EditorConfig("cmd.exe /c exit 0", Map.of());
        links = new SftpLinks(fx.sessions);
        edits = new EditManager(links, new EditCache(tmp.resolve("cache")), () -> fakeEditor, sshOps, () -> null,
                p -> new SudoWriter.SudoPassword() { // hanya dibuat, tidak dipakai (tidak ada upload sudo di test ini)
                    @Override
                    public char[] stored() {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public char[] prompt() {
                        throw new UnsupportedOperationException();
                    }
                }, ValidationHooks::defaults);
    }

    @AfterEach
    void tearDown() throws Exception {
        edits.close();
        sshOps.shutdownNow();
        fx.close();
    }

    @Test
    void simpanFileLokalLangsungTerupload() throws Exception {
        Files.writeString(fx.remoteRoot.resolve("config.yml"), "port: 80\n");

        edits.open(fx.profile, "/config.yml");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        Path local = entry.session().localFile();
        assertThat(local).hasContent("port: 80\n");

        Files.writeString(local, "port: 8080\n");

        await().atMost(Duration.ofSeconds(10))
                .until(() -> Files.readString(fx.remoteRoot.resolve("config.yml")).equals("port: 8080\n"));
        await().atMost(Duration.ofSeconds(5)).until(() -> entry.session().state() == State.EDITING
                && entry.session().lastUpload() != null);

        // membuka file yang sama tidak membuat sesi kedua
        edits.open(fx.profile, "/config.yml");
        Thread.sleep(500);
        assertThat(edits.entries()).hasSize(1);

        edits.close(entry);
        assertThat(edits.entries()).isEmpty();
        assertThat(local).doesNotExist();
    }

    @Test
    void bukaUlangSetelahFileDitimpaDariLuarMemakaiIsiServerTerbaru() throws Exception {
        Path remote = fx.remoteRoot.resolve("app.conf");
        Files.writeString(remote, "v=1\n");
        edits.open(fx.profile, "/app.conf");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        Path local = entry.session().localFile();

        // ditimpa lewat upload panel SFTP / sesi lain, sesi edit masih terbuka (editor non-wait)
        Files.writeString(remote, "v=2-diupload-ulang\n");
        Files.setLastModifiedTime(remote, java.nio.file.attribute.FileTime.from(java.time.Instant.now().plusSeconds(60)));

        edits.open(fx.profile, "/app.conf");

        await().atMost(Duration.ofSeconds(10)).until(() -> Files.readString(local).equals("v=2-diupload-ulang\n"));
        assertThat(edits.entries()).containsExactly(entry);

        // save berikutnya ter-upload tanpa konflik
        Files.writeString(local, "v=3\n");
        await().atMost(Duration.ofSeconds(10)).until(() -> Files.readString(remote).equals("v=3\n"));
    }

    @Test
    void bukaUlangDenganPerubahanLokalTertundaDanServerBerubahMenanyakanUser() throws Exception {
        Path remote = fx.remoteRoot.resolve("app.conf");
        Files.writeString(remote, "v=1\n");
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        edits.setAsker((title, message, choices) -> {
            if (title.startsWith("Line ending")) {
                return 2; // batal: perubahan lokal (CRLF) tetap tertunda
            }
            asked.incrementAndGet();
            return 0; // muat versi server
        });
        edits.open(fx.profile, "/app.conf");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var session = edits.entries().getFirst().session();
        Files.writeString(session.localFile(), "v=lokal\r\n");
        await().atMost(Duration.ofSeconds(10)).until(() -> session.state() == State.NEEDS_ATTENTION);
        Files.writeString(remote, "v=server\n");
        Files.setLastModifiedTime(remote, java.nio.file.attribute.FileTime.from(java.time.Instant.now().plusSeconds(60)));

        edits.open(fx.profile, "/app.conf");

        await().atMost(Duration.ofSeconds(10)).until(() -> Files.readString(session.localFile()).equals("v=server\n"));
        assertThat(asked).hasValue(1);
        assertThat(session.hasPendingChanges()).isFalse();
    }

    @Test
    void editSebagaiRootPadaFileYangSudahDibukaTanpaSudoMemakaiSudo() throws Exception {
        Files.writeString(fx.remoteRoot.resolve("root.conf"), "a=1\n");
        edits.open(fx.profile, "/root.conf");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        assertThat(entry.isSudo()).isFalse();

        edits.openAsRoot(fx.profile, "/root.conf");

        await().atMost(Duration.ofSeconds(10)).until(entry::isSudo);
        assertThat(edits.entries()).containsExactly(entry); // sesi & file lokal yang sama, tidak dobel
    }

    @Test
    void fileRootDitanyaSetiapDibukaDanLihatSajaTidakMembuatSesi() throws Exception {
        fx.server.server().setCommandFactory((channel, command) -> new ExitWith(1)); // test -w/-O: tidak bisa ditulis
        // tanpa ekstensi: "lihat saja" memakai editor palsu, bukan aplikasi default Windows di mesin yang menjalankan test
        Files.writeString(fx.remoteRoot.resolve("rootfile"), "a=1\n");
        var answers = new java.util.concurrent.LinkedBlockingQueue<>(java.util.List.of(1, 0, 1, 0)); // 1 = lihat saja, 0 = sudo
        var asked = new java.util.concurrent.atomic.AtomicInteger();
        edits.setAsker((title, message, choices) -> {
            asked.incrementAndGet();
            return answers.remove();
        });
        var messages = new java.util.concurrent.CopyOnWriteArrayList<String>();
        edits.addActivityListener(fx.profile.id(), (level, text) -> messages.add(text));
        java.util.function.LongSupplier views =
                () -> messages.stream().filter(m -> m.startsWith("Salinan /rootfile dibuka")).count();

        edits.open(fx.profile, "/rootfile"); // lihat saja: salinan sementara, tanpa sesi edit
        await().atMost(Duration.ofSeconds(10)).until(() -> views.getAsLong() == 1);
        assertThat(edits.entries()).isEmpty();

        edits.open(fx.profile, "/rootfile"); // ditanya lagi; pilih sudo
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        assertThat(entry.isSudo()).isTrue();
        assertThat(asked).hasValue(2);

        edits.open(fx.profile, "/rootfile"); // ketiga: tetap ditanya; lihat saja tidak mengubah sesi sudo yang ada
        await().atMost(Duration.ofSeconds(10)).until(() -> views.getAsLong() == 2);
        assertThat(edits.entries()).containsExactly(entry);
        assertThat(entry.isSudo()).isTrue();

        edits.open(fx.profile, "/rootfile"); // keempat: ditanya lagi; sudo memakai sesi yang sama
        await().atMost(Duration.ofSeconds(10))
                .until(() -> messages.stream().anyMatch(m -> m.startsWith("/rootfile dimuat ulang")));
        assertThat(asked).hasValue(4);
        assertThat(edits.entries()).containsExactly(entry);
    }

    @Test
    void fileBesarDikonfirmasiDuluDanBisaDibatalkan() throws Exception {
        batalkanKonfirmasi(dev.egateza.termul.sftp.edit.RemoteEditSession.LARGE_SIZE, "File besar: /besar.sql");
    }

    @Test
    void fileSangatBesarDiberiPeringatanLebihKerasTapiTidakDitolak() throws Exception {
        batalkanKonfirmasi(dev.egateza.termul.sftp.edit.RemoteEditSession.VERY_LARGE_SIZE,
                "File sangat besar: /besar.sql");
    }

    @Test
    void fileBesarYangSesinyaMasihAdaTetapDikonfirmasiSaatDibukaLagi() throws Exception {
        try (var f = new java.io.RandomAccessFile(fx.remoteRoot.resolve("besar").toFile(), "rw")) {
            f.setLength(dev.egateza.termul.sftp.edit.RemoteEditSession.LARGE_SIZE);
        }
        var answers = new java.util.concurrent.LinkedBlockingQueue<>(java.util.List.of(0, 1, 1)); // lanjut, batal, batal
        var messages = new java.util.concurrent.CopyOnWriteArrayList<String>();
        edits.addActivityListener(fx.profile.id(), (level, text) -> messages.add(text));
        edits.setAsker((title, message, choices) -> {
            assertThat(title).isEqualTo("File besar: /besar");
            return answers.remove();
        });
        java.util.function.LongSupplier cancelled =
                () -> messages.stream().filter("Membuka /besar dibatalkan"::equals).count();

        edits.open(fx.profile, "/besar");
        await().atMost(Duration.ofSeconds(20)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();

        edits.open(fx.profile, "/besar"); // klik dua kali lagi
        await().atMost(Duration.ofSeconds(10)).until(() -> cancelled.getAsLong() == 1);
        edits.reopenEditor(entry);        // "Buka lagi" di daftar edit
        await().atMost(Duration.ofSeconds(10)).until(() -> cancelled.getAsLong() == 2);

        assertThat(answers).isEmpty();
        assertThat(edits.entries()).containsExactly(entry); // sesi tetap ada
        assertThat(messages).noneMatch(m -> m.contains("dimuat ulang"));
    }

    @Test
    void hanyaTombolBerbahayaYangMerahDenganWarnaCarbon() throws Exception {
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var before = javax.swing.UIManager.getLookAndFeel();
            try {
                for (var laf : java.util.List.of(new dev.egateza.termul.app.themes.CarbonLaf(),
                        new dev.egateza.termul.app.themes.CarbonDarkLaf())) {
                    javax.swing.UIManager.setLookAndFeel(laf);
                    periksaTombolMerah();
                }
            } catch (javax.swing.UnsupportedLookAndFeelException e) {
                throw new AssertionError(e);
            } finally {
                try {
                    javax.swing.UIManager.setLookAndFeel(before);
                } catch (javax.swing.UnsupportedLookAndFeelException e) {
                    throw new AssertionError(e);
                }
            }
        });
    }

    private static void periksaTombolMerah() {
        var pane = EditManager.optionPane("pesan", new Object[] {new EditManager.DangerChoice("Tetap edit"), "Batal"});
        var danger = button(pane, "Tetap edit");
        assertThat(danger.getBackground().getRGB()).isEqualTo(0xFFDA1E28);
        assertThat(danger.getForeground().getRGB()).isEqualTo(0xFFFFFFFF);
        assertThat(button(pane, "Batal").getBackground().getRGB()).isNotEqualTo(0xFFDA1E28);
        assertThat(pane.getInitialValue()).isEqualTo("Batal");
    }

    private static javax.swing.JButton button(java.awt.Container c, String text) {
        for (var child : c.getComponents()) {
            if (child instanceof javax.swing.JButton b && text.equals(b.getText())) {
                return b;
            }
            if (child instanceof java.awt.Container inner && button(inner, text) instanceof javax.swing.JButton b) {
                return b;
            }
        }
        return null;
    }

    private void batalkanKonfirmasi(long size, String expectedTitle) throws Exception {
        try (var f = new java.io.RandomAccessFile(fx.remoteRoot.resolve("besar.sql").toFile(), "rw")) {
            f.setLength(size);
        }
        var titles = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var messages = new java.util.concurrent.CopyOnWriteArrayList<String>();
        edits.addActivityListener(fx.profile.id(), (level, text) -> messages.add(text));
        edits.setAsker((title, message, choices) -> {
            titles.add(title);
            assertThat(choices).containsExactly(new EditManager.DangerChoice("Tetap edit"), "Batal");
            return 1; // batal
        });

        edits.open(fx.profile, "/besar.sql");

        await().atMost(Duration.ofSeconds(10)).until(() -> messages.contains("Membuka /besar.sql dibatalkan"));
        assertThat(titles).containsExactly(expectedTitle);
        assertThat(edits.entries()).isEmpty();
    }

    /** Command exec yang langsung selesai dengan exit status tertentu. */
    private static final class ExitWith implements org.apache.sshd.server.command.Command {
        private final int status;
        private org.apache.sshd.server.ExitCallback callback;

        ExitWith(int status) {
            this.status = status;
        }

        @Override
        public void setInputStream(java.io.InputStream in) {
        }

        @Override
        public void setOutputStream(java.io.OutputStream out) {
        }

        @Override
        public void setErrorStream(java.io.OutputStream err) {
        }

        @Override
        public void setExitCallback(org.apache.sshd.server.ExitCallback callback) {
            this.callback = callback;
        }

        @Override
        public void start(org.apache.sshd.server.channel.ChannelSession channel, org.apache.sshd.server.Environment env) {
            callback.onExit(status);
        }

        @Override
        public void destroy(org.apache.sshd.server.channel.ChannelSession channel) {
        }
    }

    @Test
    void closeProfileMenutupSesiEditDanMenghapusCache() throws Exception {
        Files.writeString(fx.remoteRoot.resolve("a.conf"), "a=1\n");
        edits.open(fx.profile, "/a.conf");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        Path local = entry.session().localFile();
        assertThat(edits.openCount(fx.profile.id())).isEqualTo(1);
        assertThat(edits.openCount(java.util.UUID.randomUUID())).isZero();

        edits.closeProfile(fx.profile.id());

        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().isEmpty());
        assertThat(local).doesNotExist();
        edits.close(entry); // ditutup dua kali (tracker + tab): tidak error, koneksi tidak dilepas dua kali
        assertThat(entry.session().state()).isEqualTo(State.CLOSED);
    }

    @Test
    void koneksiPutusSaatEditLaluSimpanSambungUlangDanTerupload() throws Exception {
        Files.writeString(fx.remoteRoot.resolve("app.conf"), "a=1\n");
        edits.open(fx.profile, "/app.conf");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        var entry = edits.entries().getFirst();
        var oldFiles = entry.session().files();

        oldFiles.close(); // koneksi SFTP terputus (timeout) sementara file masih terbuka di editor
        assertThat(oldFiles.isOpen()).isFalse();
        Files.writeString(entry.session().localFile(), "a=2\n");

        await().atMost(Duration.ofSeconds(15))
                .until(() -> Files.readString(fx.remoteRoot.resolve("app.conf")).equals("a=2\n"));
        assertThat(entry.session().files()).isNotSameAs(oldFiles);
        assertThat(entry.session().files().isOpen()).isTrue();
    }

    @Test
    void aktivitasEditTampilUntukPanelSftpProfilYangSama() throws Exception {
        Files.writeString(fx.remoteRoot.resolve("x.txt"), "1");
        var messages = new java.util.concurrent.CopyOnWriteArrayList<String>();
        edits.addActivityListener(fx.profile.id(), (level, text) -> messages.add(level + ": " + text));
        edits.addActivityListener(java.util.UUID.randomUUID(), (level, text) -> messages.add("SALAH: " + text));

        edits.open(fx.profile, "/x.txt");
        await().atMost(Duration.ofSeconds(10)).until(() -> edits.entries().size() == 1);
        Files.writeString(edits.entries().getFirst().session().localFile(), "2");

        await().atMost(Duration.ofSeconds(10)).until(() -> messages.stream().anyMatch(m -> m.startsWith("SUCCESS")
                && m.contains("/x.txt berhasil diupload")));
        assertThat(messages).anyMatch(m -> m.startsWith("INFO") && m.contains("Mengupload /x.txt"));
        assertThat(messages).noneMatch(m -> m.startsWith("SALAH"));
    }
}
