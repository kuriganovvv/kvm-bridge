package kvm;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ItemEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public final class Ui implements ModeController.Listener {

    private static final Color COLOR_A = new Color(0x37474F);
    private static final Color COLOR_B = new Color(0x1565C0);
    private static final Color COLOR_OK = new Color(0x2E7D32);
    private static final Color COLOR_BAD = new Color(0xC62828);
    private static final Color COLOR_WARN = new Color(0xEF6C00);
    private static final Color PANEL_BG = new Color(0xF5F6F8);
    private static final Font FONT_SMALL = new Font("Segoe UI", Font.PLAIN, 12);

    private static final class Resolution {
        final int w;
        final int h;
        final String label;

        Resolution(int w, int h, String label) {
            this.w = w;
            this.h = h;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final Resolution CUSTOM = new Resolution(0, 0, "Своё…");
    private static final Resolution[] PRESETS = {
            new Resolution(1280, 720, "1280 × 720"),
            new Resolution(1366, 768, "1366 × 768"),
            new Resolution(1440, 900, "1440 × 900"),
            new Resolution(1600, 900, "1600 × 900"),
            new Resolution(1920, 1080, "1920 × 1080"),
            new Resolution(2560, 1440, "2560 × 1440"),
            new Resolution(3840, 2160, "3840 × 2160"),
    };

    private final ModeController controller;
    private final DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final JFrame frame = new JFrame("ESP32 KVM Bridge — host A");
    private final JComboBox<SerialLink.PortInfo> portCombo = new JComboBox<>();
    private final JButton refreshBtn = new JButton("Обновить");
    private final JButton connectBtn = new JButton("Подключить");

    private final JPanel banner = new JPanel(new BorderLayout());
    private final JLabel modeLabel = new JLabel("РЕЖИМ A");
    private final JLabel modeHint = new JLabel("физическая мышь работает на этом ноутбуке");

    private final JLabel bleLabel = new JLabel("—");
    private final JLabel espModeLabel = new JLabel("—");
    private final JLabel potLabel = new JLabel("—");
    private final JLabel bCursorLabel = new JLabel("—");
    private final JLabel reasonLabel = new JLabel("—");

    private final JButton toggleBtn = new JButton("Переключить на B");
    private final JButton panicBtn = new JButton("Аварийно на A");

    private final JCheckBox edgeBox = new JCheckBox("Переход по краю экрана");
    private final JComboBox<ModeController.EdgeSide> sideCombo =
            new JComboBox<>(ModeController.EdgeSide.values());
    private final JComboBox<Resolution> resCombo = new JComboBox<>(PRESETS);
    private final JSpinner bWidthSpinner =
            new JSpinner(new SpinnerNumberModel(1920, 640, 7680, 10));
    private final JSpinner bHeightSpinner =
            new JSpinner(new SpinnerNumberModel(1080, 480, 4320, 10));
    private final JPanel sizePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
    private final JButton resetBButton = new JButton("Курсор B → центр");

    private boolean updating = false;

    public Ui(ModeController controller) {
        this.controller = controller;
        controller.setListener(this);
        build();
        selectResolution(controller.getBWidth(), controller.getBHeight());
        refreshPorts();
    }

    public void show() {
        frame.setVisible(true);
    }

    private void build() {
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.setLayout(new BorderLayout(10, 8));
        ((JPanel) frame.getContentPane()).setBorder(
                BorderFactory.createEmptyBorder(10, 12, 10, 12));
        frame.getContentPane().setBackground(PANEL_BG);

        frame.add(buildHeader(), BorderLayout.NORTH);
        frame.add(buildBody(), BorderLayout.CENTER);
        frame.add(buildFooter(), BorderLayout.SOUTH);

        frame.pack();
        frame.setMinimumSize(new Dimension(720, 430));
        frame.setLocationRelativeTo(null);

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                connectBtn.setEnabled(false);
                toggleBtn.setEnabled(false);
                panicBtn.setEnabled(false);
                Thread t = new Thread(() -> {
                    controller.shutdown();
                    SwingUtilities.invokeLater(() -> {
                        frame.dispose();
                        System.exit(0);
                    });
                }, "app-shutdown");
                t.setDaemon(false);
                t.start();
            }
        });
    }

    private JPanel buildHeader() {
        JPanel header = new JPanel(new BorderLayout(8, 6));
        header.setOpaque(false);

        JPanel conn = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        conn.setOpaque(false);
        conn.add(new JLabel("COM:"));
        portCombo.setPreferredSize(new Dimension(250, 26));
        conn.add(portCombo);
        conn.add(refreshBtn);
        conn.add(connectBtn);
        header.add(conn, BorderLayout.NORTH);

        modeLabel.setFont(new Font("Segoe UI", Font.BOLD, 20));
        modeLabel.setForeground(Color.WHITE);
        modeLabel.setBorder(BorderFactory.createEmptyBorder(6, 10, 0, 10));
        modeLabel.setHorizontalAlignment(SwingConstants.LEFT);
        modeHint.setFont(FONT_SMALL);
        modeHint.setForeground(new Color(0xE3F2FD));
        modeHint.setBorder(BorderFactory.createEmptyBorder(0, 10, 6, 10));
        banner.setBackground(COLOR_A);
        banner.add(modeLabel, BorderLayout.NORTH);
        banner.add(modeHint, BorderLayout.CENTER);
        header.add(banner, BorderLayout.SOUTH);

        refreshBtn.addActionListener(e -> refreshPorts());
        connectBtn.addActionListener(e -> toggleConnection());
        return header;
    }

    private JPanel buildBody() {
        JPanel body = new JPanel(new BorderLayout(0, 8));
        body.setOpaque(false);

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(buildStatusCard());
        top.add(Box.createVerticalStrut(6));
        top.add(buildControlsRow());
        top.add(Box.createVerticalStrut(6));
        top.add(buildOptionsRow());

        body.add(top, BorderLayout.NORTH);
        return body;
    }

    private JPanel buildStatusCard() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBackground(Color.WHITE);
        p.setBorder(BorderFactory.createTitledBorder("Состояние"));

        addCell(p, 0, 0, "B (BLE):", bleLabel, false);
        addCell(p, 2, 0, "ESP32:", espModeLabel, false);
        addCell(p, 0, 1, "Пот:", potLabel, false);
        addCell(p, 2, 1, "Курсор B:", bCursorLabel, false);
        addCell(p, 0, 2, "Событие:", reasonLabel, true);
        return p;
    }

    private void addCell(JPanel p, int gx, int gy, String name, JLabel value, boolean span) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = gx;
        c.gridy = gy;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(1, 6, 1, 6);
        p.add(new JLabel(name), c);

        c = new GridBagConstraints();
        c.gridx = gx + 1;
        c.gridy = gy;
        c.gridwidth = span ? 3 : 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(1, 0, 1, 8);
        value.setFont(FONT_SMALL);
        p.add(value, c);
    }

    private JPanel buildControlsRow() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        p.setOpaque(false);
        toggleBtn.setFont(new Font("Segoe UI", Font.BOLD, 13));
        p.add(toggleBtn);
        p.add(panicBtn);

        toggleBtn.addActionListener(e -> controller.toggleMode("Кнопка в окне"));
        panicBtn.addActionListener(e -> controller.forceToA("Кнопка «аварийно» в окне"));
        return p;
    }

    private JPanel buildOptionsRow() {
        JPanel wrap = new JPanel();
        wrap.setOpaque(false);
        wrap.setLayout(new BoxLayout(wrap, BoxLayout.Y_AXIS));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row1.setOpaque(false);
        edgeBox.setSelected(controller.isEdgeEnabled());
        sideCombo.setSelectedItem(controller.getEdgeSide());
        row1.add(edgeBox);
        row1.add(new JLabel("B:"));
        row1.add(sideCombo);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        row2.setOpaque(false);
        sizePanel.setOpaque(false);
        sizePanel.add(bWidthSpinner);
        sizePanel.add(new JLabel("×"));
        sizePanel.add(bHeightSpinner);
        resCombo.setPreferredSize(new Dimension(120, 26));
        row2.add(new JLabel("Экран B:"));
        row2.add(resCombo);
        row2.add(sizePanel);
        row2.add(resetBButton);

        wrap.add(row1);
        wrap.add(Box.createVerticalStrut(4));
        wrap.add(row2);

        edgeBox.addItemListener(e -> {
            if (!updating) {
                controller.setEdgeEnabled(e.getStateChange() == ItemEvent.SELECTED, "UI");
            }
        });
        sideCombo.addActionListener(e -> {
            if (!updating) {
                controller.setEdgeSide((ModeController.EdgeSide) sideCombo.getSelectedItem(), "UI");
            }
        });
        resCombo.addActionListener(e -> {
            if (updating) {
                return;
            }
            Resolution r = (Resolution) resCombo.getSelectedItem();
            if (r == CUSTOM) {
                bWidthSpinner.setEnabled(true);
                bHeightSpinner.setEnabled(true);
                applyBSize();
            } else if (r != null) {
                bWidthSpinner.setValue(r.w);
                bHeightSpinner.setValue(r.h);
                bWidthSpinner.setEnabled(false);
                bHeightSpinner.setEnabled(false);
                controller.setBScreenSize(r.w, r.h, "UI");
            }
        });
        bWidthSpinner.addChangeListener(e -> applyBSize());
        bHeightSpinner.addChangeListener(e -> applyBSize());
        resetBButton.addActionListener(e -> controller.resetBCursor("UI"));
        return wrap;
    }

    private JLabel buildFooter() {
        JLabel hint = new JLabel();
        hint.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        hint.setForeground(new Color(0x546E7A));
        footerHint = hint;
        updateHotkeyHint();
        hint.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        return hint;
    }

    private JLabel footerHint;

    private void updateHotkeyHint() {
        String key = controller.getToggleHotkeyName();
        String keyText = key == null ? "горячая клавиша занята" : key;
        if (footerHint == null) {
            return;
        }
        footerHint.setText("<html><b>" + keyText + "</b> — A/B · <b>Ctrl+Alt+Q</b> — "
                + "аварийно на A · кнопки платы: <b>1</b> A/B, <b>2</b> → A, "
                + "<b>3</b> BLE, <b>4</b> край</html>");
    }

    public void refreshPorts() {
        List<SerialLink.PortInfo> ports = SerialLink.listPorts();
        String selected = null;
        SerialLink.PortInfo current = (SerialLink.PortInfo) portCombo.getSelectedItem();
        if (current != null) {
            selected = current.systemName;
        }

        DefaultComboBoxModel<SerialLink.PortInfo> model = new DefaultComboBoxModel<>();
        for (SerialLink.PortInfo p : ports) {
            model.addElement(p);
        }
        portCombo.setModel(model);

        if (selected != null) {
            selectPort(selected);
        }
        if (portCombo.getSelectedItem() == null) {
            SerialLink.PortInfo auto = SerialLink.autoDetectPort();
            if (auto != null && ports.stream().anyMatch(p -> p.systemName.equals(auto.systemName))) {
                selectPort(auto.systemName);
            }
        }
    }

    private void selectPort(String systemName) {
        for (int i = 0; i < portCombo.getItemCount(); i++) {
            SerialLink.PortInfo p = portCombo.getItemAt(i);
            if (p.systemName.equals(systemName)) {
                portCombo.setSelectedIndex(i);
                return;
            }
        }
    }

    private void toggleConnection() {
        if (controller.isLinkOpen()) {
            controller.disconnect();
            return;
        }
        SerialLink.PortInfo p = (SerialLink.PortInfo) portCombo.getSelectedItem();
        if (p == null) {
            p = SerialLink.autoDetectPort();
        }
        if (p == null) {
            reasonLabel.setText("COM-порт не найден — подключите ESP32 по USB");
            return;
        }
        connectBtn.setEnabled(false);
        connectBtn.setText("Открываю…");
        controller.connect(p);
    }

    public void autoConnect() {
        updateHotkeyHint();
        SerialLink.PortInfo auto = SerialLink.autoDetectPort();
        if (auto == null) {
            reasonLabel.setText("ESP32 не найден — выберите COM-порт вручную");
            return;
        }
        selectPort(auto.systemName);
        connectBtn.setEnabled(false);
        connectBtn.setText("Открываю…");
        controller.connect(auto);
    }

    private void selectResolution(int w, int h) {
        updating = true;
        Resolution match = null;
        for (Resolution r : PRESETS) {
            if (r.w == w && r.h == h) {
                match = r;
                break;
            }
        }
        if (match != null) {
            resCombo.setSelectedItem(match);
            bWidthSpinner.setValue(w);
            bHeightSpinner.setValue(h);
            bWidthSpinner.setEnabled(false);
            bHeightSpinner.setEnabled(false);
        } else {
            resCombo.setSelectedItem(CUSTOM);
            bWidthSpinner.setValue(w);
            bHeightSpinner.setValue(h);
            bWidthSpinner.setEnabled(true);
            bHeightSpinner.setEnabled(true);
        }
        updating = false;
    }

    private void applyBSize() {
        if (updating) {
            return;
        }
        if (resCombo.getSelectedItem() != CUSTOM) {
            return;
        }
        controller.setBScreenSize((Integer) bWidthSpinner.getValue(),
                (Integer) bHeightSpinner.getValue(), "UI");
    }

    @Override
    public void onModeChanged(boolean modeB, String reason) {
        SwingUtilities.invokeLater(() -> {
            String key = controller.getToggleHotkeyName();
            String keyText = key == null ? "кнопка 1 / окно" : key;
            modeLabel.setText(modeB ? "РЕЖИМ B" : "РЕЖИМ A");
            banner.setBackground(modeB ? COLOR_B : COLOR_A);
            toggleBtn.setText(modeB
                    ? "Вернуть на A  (" + keyText + ")"
                    : "Переключить на B  (" + keyText + ")");
            reasonLabel.setText(reason + " · " + LocalTime.now().format(timeFmt));
            refreshModeHint();
            updateHotkeyHint();
        });
    }

    private void refreshModeHint() {
        if (controller.isModeB()) {
            String key = controller.getToggleHotkeyName();
            String keyText = key == null ? "кнопка 1 / окно" : key;
            modeHint.setText("мышь и клавиатура на ноутбуке B — вернуть: край экрана B, "
                    + keyText + " или кнопка 1");
        } else {
            modeHint.setText("физическая мышь и клавиатура работают на этом ноутбуке");
        }
    }

    @Override
    public void onStatus(Protocol.Status s) {
        SwingUtilities.invokeLater(() -> {
            if (s.bleConnected) {
                bleLabel.setText("подключён");
                bleLabel.setForeground(COLOR_OK);
            } else if (s.advertising()) {
                bleLabel.setText("advertising — ждёт подключения");
                bleLabel.setForeground(COLOR_WARN);
            } else {
                bleLabel.setText("НЕТ СВЯЗИ");
                bleLabel.setForeground(COLOR_BAD);
            }

            espModeLabel.setText(s.modeB() ? "B" : "A");
            potLabel.setText(s.pot + " → ×" + String.format("%.2f", controller.getSensitivity()));

            int[] est = controller.getEstimatedBCursor();
            bCursorLabel.setText(est == null ? "—" : est[0] + ", " + est[1]);
        });
    }

    @Override
    public void onLinkChanged(boolean connected, String portDescription) {
        SwingUtilities.invokeLater(() -> {
            if (connected) {
                connectBtn.setText("Отключить");
                connectBtn.setEnabled(true);
                portCombo.setEnabled(false);
                refreshBtn.setEnabled(false);
            } else {
                bleLabel.setText("—");
                bleLabel.setForeground(Color.DARK_GRAY);
                espModeLabel.setText("—");
                potLabel.setText("—");
                bCursorLabel.setText("—");
                connectBtn.setText("Подключить");
                connectBtn.setEnabled(true);
                portCombo.setEnabled(true);
                refreshBtn.setEnabled(true);
            }
        });
    }

    @Override
    public void onSettingsChanged(boolean edgeEnabled, ModeController.EdgeSide side,
                                  int bWidth, int bHeight) {
        SwingUtilities.invokeLater(() -> {
            updating = true;
            edgeBox.setSelected(edgeEnabled);
            sideCombo.setSelectedItem(side);
            updating = false;
            selectResolution(bWidth, bHeight);
        });
    }
}
