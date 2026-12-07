package dev.egateza.termul.app.sftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.egateza.termul.sftp.RemoteFileException;
import dev.egateza.termul.sftp.TransferListener;
import dev.egateza.termul.sftp.TreeTransfer;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class FileOpLogTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(FileOpLog.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final FileOpLog ops = new FileOpLog("dev@server");

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    private List<String> lines() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    void uploadFileSelesaiMencatatHostPathUkuranDanDurasi() throws Exception {
        var op = ops.transfer("Upload", "D:\\data\\app.jar", "/opt/app.jar");
        op.run(() -> op.track(TransferListener.NONE).progress(2048, 2048));
        op.finished(false, null);

        assertThat(lines()).singleElement().asString()
                .matches("Upload selesai: dev@server D:\\\\data\\\\app\\.jar → /opt/app\\.jar \\(2\\.0 KB, \\d+\\.\\d dtk\\)");
    }

    @Test
    void folderMencatatJumlahFileDanYangDilewati() {
        ops.transfer("Download", "/etc/app", "D:\\app")
                .finished(false, new TreeTransfer.Result(18, 3, 1024, List.of("link")));

        assertThat(lines()).singleElement().asString()
                .startsWith("Download folder selesai: dev@server /etc/app → D:\\app (18 file, 1 dilewati, 1.0 KB, ");
    }

    @Test
    void dilewatiTidakDicatatSelesai() {
        ops.transfer("Upload", "a", "/a").finished(true, null);

        assertThat(lines()).containsExactly("Upload dilewati, tujuan sudah ada: dev@server a → /a");
    }

    @Test
    void batalDanGagalDicatatLaluDiteruskan() {
        assertThatThrownBy(() -> ops.transfer("Upload", "a", "/a").run(() -> {
            throw new RemoteFileException.Cancelled();
        })).isInstanceOf(RemoteFileException.Cancelled.class);
        assertThatThrownBy(() -> ops.transfer("Upload", "b", "/b").run(() -> {
            throw new RemoteFileException("disk penuh");
        })).hasMessage("disk penuh");

        assertThat(lines()).containsExactly("Upload dibatalkan: dev@server a → /a (0 B terkirim)",
                "Upload gagal: dev@server b → /b: disk penuh");
    }

    @Test
    void operasiFile() {
        ops.createdDirectory("/srv/baru");
        ops.renamed("/srv/a", "/srv/b");
        ops.changedMode("/srv/b", 0644, 0755);
        ops.deleted("/srv/b", false);
        ops.deleted("/srv/baru", true);

        assertThat(lines()).containsExactly("Folder dibuat: dev@server /srv/baru",
                "Rename: dev@server /srv/a → /srv/b",
                "Chmod: dev@server /srv/b (0644 → 0755)",
                "File dihapus: dev@server /srv/b",
                "Folder dihapus: dev@server /srv/baru");
    }

    @Test
    void namaFileTidakBisaMemalsukanBarisLog() {
        ops.deleted("/tmp/x\n2026-01-01 INFO palsu\r", false);

        assertThat(lines()).containsExactly("File dihapus: dev@server /tmp/x?2026-01-01 INFO palsu?");
    }
}
