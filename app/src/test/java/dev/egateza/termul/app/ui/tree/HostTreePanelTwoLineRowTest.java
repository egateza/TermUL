package dev.egateza.termul.app.ui.tree;

import static org.assertj.core.api.Assertions.assertThat;

import dev.egateza.termul.core.profile.HostProfile;
import dev.egateza.termul.core.profile.ProfileSnapshot;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Proxy;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JTree;
import javax.swing.SwingConstants;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.Test;

/** Prototipe "TermUL Desktop": akun (user@alamat) tampil di bawah nama profil di sidebar. */
class HostTreePanelTwoLineRowTest {

    private final HostProfile dev = HostProfile.create("development", "192.168.57.4", "ega").withGroup("Development");

    @Test
    void akunDiBarisKeduaDanIkonRataAtas() {
        var panel = new HostTreePanel(noActions());
        panel.setSnapshot(new ProfileSnapshot(ProfileSnapshot.CURRENT_VERSION, List.of(), List.of(dev)));
        var tree = tree(panel);

        int hostRow = rowOf(tree, true);
        int groupRow = rowOf(tree, false);
        var label = (JLabel) tree.getCellRenderer().getTreeCellRendererComponent(tree,
                tree.getPathForRow(hostRow).getLastPathComponent(), false, false, true, hostRow, false);

        assertThat(label.getText()).contains("development<br>").contains("ega@192.168.57.4");
        assertThat(label.getText().indexOf("development")).isLessThan(label.getText().indexOf("ega@"));
        assertThat(label.getVerticalTextPosition()).isEqualTo(SwingConstants.TOP);
        assertThat(tree.getRowHeight()).isZero();
        assertThat(tree.getRowBounds(hostRow).height).isGreaterThan(tree.getRowBounds(groupRow).height);

        // renderer dipakai ulang: node grup kembali ke perataan tengah
        var group = (JLabel) tree.getCellRenderer().getTreeCellRendererComponent(tree,
                tree.getPathForRow(groupRow).getLastPathComponent(), false, true, false, groupRow, false);
        assertThat(group.getVerticalTextPosition()).isEqualTo(SwingConstants.CENTER);
    }

    @Test
    void namaDanAkunDiEscape() {
        var p = HostProfile.create("a<b>&c", "10.0.0.1", "u");

        assertThat(HostTreePanel.Renderer.hostHtml("", p, 12))
                .contains("a&lt;b&gt;&amp;c<br>")
                .contains("font-size:11pt")
                .contains("u@10.0.0.1");
    }

    private static int rowOf(JTree tree, boolean host) {
        for (int row = 0; row < tree.getRowCount(); row++) {
            Object uo = ((DefaultMutableTreeNode) tree.getPathForRow(row).getLastPathComponent()).getUserObject();
            if (host ? uo instanceof HostProfile : uo instanceof HostTreeModelBuilder.GroupNode) {
                return row;
            }
        }
        throw new AssertionError("Baris tidak ada");
    }

    private static HostTreePanel.Actions noActions() {
        return (HostTreePanel.Actions) Proxy.newProxyInstance(HostTreePanel.Actions.class.getClassLoader(),
                new Class<?>[] {HostTreePanel.Actions.class}, (proxy, method, args) -> null);
    }

    private static JTree tree(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof JTree tree) {
                return tree;
            }
            if (c instanceof Container child) {
                JTree found = tree(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
