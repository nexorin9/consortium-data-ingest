package io.chaosforge.consortium.ui;

import io.chaosforge.consortium.StateMachines;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

/**
 * 成员机构树：医共体 → 成员机构 → 数据集三层。
 *
 * <p>每个节点带接入状态徽标与最近同步时间；多机构切换时各自状态保存在
 * {@link #stateOf(String)} 缓存中，不丢失。无数据时展示空态。
 */
public class InstitutionTree extends JPanel {

    private static final long serialVersionUID = 1L;

    /** 一条成员机构数据。 */
    public record Institution(String id, String name, String accessState,
                              String lastSyncAt, List<String> datasets) {
        /** 便捷构造：无数据集。 */
        public static Institution of(String id, String name, String accessState, String lastSyncAt) {
            return new Institution(id, name, accessState, lastSyncAt, List.of());
        }
    }

    /** 树节点用户对象。 */
    private record Node(String label, String badge, String lastSync, int kind) {}

    private final DefaultMutableTreeNode root = new DefaultMutableTreeNode(
            new Node("医共体", "", "", 0));
    private final DefaultTreeModel model = new DefaultTreeModel(root);
    private final JTree tree = new JTree(model);
    private final ViewState view = new ViewState();
    private final Map<String, String> stateCache = new LinkedHashMap<>();
    private final List<Institution> institutions = new ArrayList<>();

    /** 构造机构树面板。 */
    public InstitutionTree() {
        super(new BorderLayout());
        setBackground(Theme.color(Theme.C_WINDOW));
        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.setRowHeight(Theme.ROW_HEIGHT + Theme.SPACE_2);
        tree.setCellRenderer(new NodeRenderer());
        tree.setBorder(BorderFactory.createEmptyBorder(Theme.SPACE_2, 0, 0, 0));
        view.setContent(new JScrollPane(tree));
        add(view, BorderLayout.CENTER);
        setState(ThemeState.EMPTY, "尚未接入机构，点此开始接入", "", null);
    }

    /** 本类内部使用的状态别名，避免与 ViewState.State 混淆。 */
    private enum ThemeState { LOADING, EMPTY, ERROR, CONTENT }

    private void setState(ThemeState s, String text, String code, Runnable retry) {
        view.setState(switch (s) {
            case LOADING -> ViewState.State.LOADING;
            case EMPTY -> ViewState.State.EMPTY;
            case ERROR -> ViewState.State.ERROR;
            case CONTENT -> ViewState.State.CONTENT;
        }, text, code, retry);
    }

    /** 载入机构列表；空列表自动进入空态。 */
    public void setInstitutions(List<Institution> list) {
        institutions.clear();
        if (list != null) institutions.addAll(list);
        root.removeAllChildren();
        TreePath firstInstitution = null;
        for (Institution inst : institutions) {
            String zh = inst.accessState() == null ? "" : inst.accessState();
            stateCache.put(inst.id(), zh);
            DefaultMutableTreeNode instNode = new DefaultMutableTreeNode(new Node(
                    inst.name(), zh, inst.lastSyncAt(), 1));
            if (firstInstitution == null) {
                firstInstitution = new TreePath(instNode.getPath());
            }
            if (inst.datasets() != null) {
                for (String ds : inst.datasets()) {
                    instNode.add(new DefaultMutableTreeNode(new Node(ds, "", inst.lastSyncAt(), 2)));
                }
            }
            root.add(instNode);
        }
        model.reload(root);
        if (institutions.isEmpty()) {
            setState(ThemeState.EMPTY, "尚未接入机构，点此开始接入", "", null);
        } else {
            setState(ThemeState.CONTENT, "", "", null);
            if (firstInstitution != null) tree.setSelectionPath(firstInstitution);
            tree.expandPath(new TreePath(root));
        }
    }

    /** 当前机构列表（只读副本）。 */
    public List<Institution> institutions() {
        return List.copyOf(institutions);
    }

    /** 多机构切换保留的状态。 */
    public String stateOf(String institutionId) {
        return stateCache.getOrDefault(institutionId, StateMachines.Access.PENDING.zh());
    }

    /** 当前选中机构 id（未选返回空串）。 */
    public String selectedInstitutionId() {
        TreePath path = tree.getSelectionPath();
        if (path == null || path.getPathCount() < 2) return "";
        Object user = ((DefaultMutableTreeNode) path.getPathComponent(1)).getUserObject();
        if (!(user instanceof Node node)) return "";
        for (Institution inst : institutions) if (inst.name().equals(node.label())) return inst.id();
        return "";
    }

    /** 底层 JTree（供测试与外部扩展）。 */
    public JTree tree() {
        return tree;
    }

    /** 底层三态面板（供测试断言）。 */
    public ViewState view() {
        return view;
    }

    /** 节点渲染器：文字同时带状态徽标与最近同步时间，不靠颜色单独承载含义。 */
    private static final class NodeRenderer extends DefaultTreeCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean selected,
                                                      boolean expanded, boolean leaf, int row,
                                                      boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            if (value instanceof DefaultMutableTreeNode node && node.getUserObject() instanceof Node n) {
                String text = n.label();
                if (!n.badge().isEmpty()) text += " [" + n.badge() + "]";
                if (!n.lastSync().isEmpty()) text += " · 最近同步 " + n.lastSync();
                setText(text);
                setFont(Theme.font(Theme.SIZE_BODY, 0));
                setBackgroundNonSelectionColor(Theme.color(Theme.C_CARD));
                setBackgroundSelectionColor(Theme.color(Theme.C_SELECTED));
                setTextNonSelectionColor(Theme.color(Theme.C_TEXT));
                setTextSelectionColor(Theme.color(Theme.C_TEXT));
                setOpaque(true);
                if (n.badge().contains("投产") || n.badge().contains("通过")) {
                    setForeground(Theme.color(Theme.C_SUCCESS));
                } else if (n.badge().contains("停用") || n.badge().contains("失败")) {
                    setForeground(Theme.color(Theme.C_DANGER));
                } else {
                    setForeground(Theme.color(Theme.C_MUTED));
                }
            }
            return this;
        }
    }
}
