package com.miniredis.client;

import com.formdev.flatlaf.FlatDarkLaf;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MiniRedisGUI extends JFrame {
    private static final String HOST = "localhost";
    private static final int PORT = 6379;

    private final Color BG = new Color(22, 24, 29);
    private final Color PANEL = new Color(29, 32, 39);
    private final Color PANEL_ALT = new Color(36, 39, 47);
    private final Color ACCENT = new Color(220, 55, 65);
    private final Color MUTED = new Color(150, 156, 168);

    // All socket operations are serialized on this one worker. This matters because
    // the MiniRedis protocol is one command line followed by one response line.
    private final ExecutorService network = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MiniRedis-GUI-Network");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean connected = new AtomicBoolean(false);

    private Socket socket;
    private BufferedReader input;
    private PrintWriter output;

    private JLabel connectionStatus;
    private JLabel keyCountLabel;
    private JLabel keyMetadataLabel;
    private JLabel statKeysValue, statPersistentValue, statExpiringValue, statStorageValue;
    private JLabel heapValueLabel, heapDetailLabel, storageDetailLabel;
    private JLabel processRamValueLabel, processRamDetailLabel;
    private JLabel persistentPercentLabel, expiringPercentLabel;
    private JLabel persistentCountLabel, expiringCountLabel;
    private JLabel capacitySummaryLabel, capacityDetailLabel;
    private KeyCompositionChart keyCompositionChart;
    private JTextField searchField;
    private JTextField keyField;
    private JTextArea valueField;
    private JTextField ttlField;
    private JTable keyTable;
    private DefaultTableModel keyModel;
    private JTextArea workbenchOutput;
    private JTextField workbenchCommand;
    private JTextArea cliOutput;
    private JTextField cliCommand;
    private JTabbedPane tabs;

    public MiniRedisGUI() {
        setTitle("MiniRedis");
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setMinimumSize(new Dimension(1050, 680));
        setSize(1280, 800);
        setLocationRelativeTo(null);
        setIconIfAvailable();
        try { FlatDarkLaf.setup(); } catch (Exception ignored) {}

        buildInterface();
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        connectAsync();
    }

    private void setIconIfAvailable() {
        try {
            var url = getClass().getResource("/miniredis-icon.png");
            if (url != null) setIconImage(new ImageIcon(url).getImage());
        } catch (Exception ignored) {
            // The application works normally if the optional icon is absent.
        }
    }

    private void buildInterface() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(BG);

        root.add(buildSidebar(), BorderLayout.WEST);

        JPanel content = new JPanel(new BorderLayout(0, 18));
        content.setBackground(BG);
        content.setBorder(new EmptyBorder(24, 28, 22, 28));
        content.add(buildTopBar(), BorderLayout.NORTH);

        tabs = new JTabbedPane();
        tabs.setBackground(BG);
        tabs.setForeground(Color.WHITE);
        tabs.addTab("  Browser  ", buildBrowser());
        tabs.addTab("  Workbench  ", buildWorkbench());
        tabs.addTab("  CLI  ", buildCli());
        tabs.addTab("  Analysis  ", buildAnalysis());
        content.add(tabs, BorderLayout.CENTER);

        root.add(content, BorderLayout.CENTER);
        setContentPane(root);
    }

    private JPanel buildSidebar() {
        JPanel side = new JPanel();
        side.setBackground(new Color(18, 20, 25));
        side.setPreferredSize(new Dimension(218, 0));
        side.setBorder(new EmptyBorder(24, 16, 20, 16));
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));

        JLabel brand = new JLabel("  ●  MiniRedis");
        brand.setFont(new Font("Segoe UI", Font.BOLD, 22));
        brand.setForeground(Color.WHITE);
        brand.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel caption = new JLabel("  DATABASE WORKSPACE");
        caption.setFont(new Font("Segoe UI", Font.BOLD, 9));
        caption.setForeground(MUTED);
        caption.setBorder(new EmptyBorder(7, 0, 28, 0));
        caption.setAlignmentX(Component.LEFT_ALIGNMENT);

        side.add(brand);
        side.add(caption);
        side.add(navButton("▦", "Browser", 0));
        side.add(Box.createVerticalStrut(7));
        side.add(navButton("⌘", "Workbench", 1));
        side.add(Box.createVerticalStrut(7));
        side.add(navButton("›_", "CLI", 2));
        side.add(Box.createVerticalStrut(7));
        side.add(navButton("▤", "Analysis", 3));
        side.add(Box.createVerticalGlue());

        JLabel serverTitle = new JLabel("SERVER");
        serverTitle.setFont(new Font("Segoe UI", Font.BOLD, 10));
        serverTitle.setForeground(MUTED);
        serverTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(serverTitle);
        side.add(Box.createVerticalStrut(8));

        JLabel address = new JLabel("  localhost:6379");
        address.setForeground(new Color(205, 209, 217));
        address.setFont(new Font("Consolas", Font.PLAIN, 12));
        address.setAlignmentX(Component.LEFT_ALIGNMENT);
        side.add(address);
        side.add(Box.createVerticalStrut(8));

        JButton reconnect = new JButton("Reconnect");
        styleSecondary(reconnect);
        reconnect.setAlignmentX(Component.LEFT_ALIGNMENT);
        reconnect.addActionListener(e -> connectAsync());
        side.add(reconnect);

        return side;
    }

    private JButton navButton(String icon, String text, int tabIndex) {
        JButton button = new JButton(icon + "    " + text);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        button.setForeground(new Color(220, 223, 230));
        button.setBackground(new Color(18, 20, 25));
        button.setBorder(new EmptyBorder(12, 10, 12, 8));
        button.setFocusPainted(false);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.addActionListener(e -> tabs.setSelectedIndex(tabIndex));
        return button;
    }

    private JPanel buildTopBar() {
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);

        JPanel titles = new JPanel();
        titles.setOpaque(false);
        titles.setLayout(new BoxLayout(titles, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("Database");
        title.setFont(new Font("Segoe UI", Font.BOLD, 27));
        title.setForeground(Color.WHITE);

        JLabel subtitle = new JLabel("Explore and manage your MiniRedis instance");
        subtitle.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        subtitle.setForeground(MUTED);

        titles.add(title);
        titles.add(Box.createVerticalStrut(4));
        titles.add(subtitle);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 9, 5));
        right.setOpaque(false);
        connectionStatus = new JLabel("● Connecting");
        connectionStatus.setForeground(new Color(238, 190, 85));
        connectionStatus.setFont(new Font("Segoe UI", Font.BOLD, 12));

        JButton ping = new JButton("PING");
        styleSecondary(ping);
        ping.addActionListener(e -> runCommand("PING", result ->
                appendWorkbench("PING", result)));

        right.add(connectionStatus);
        right.add(ping);

        top.add(titles, BorderLayout.WEST);
        top.add(right, BorderLayout.EAST);
        return top;
    }

    private JPanel buildBrowser() {
        JPanel page = new JPanel(new BorderLayout(16, 0));
        page.setBackground(BG);
        page.setBorder(new EmptyBorder(18, 0, 0, 0));

        JPanel left = panel();
        left.setLayout(new BorderLayout(0, 12));
        left.setPreferredSize(new Dimension(360, 0));
        left.setMinimumSize(new Dimension(260, 0));
        left.setBorder(new EmptyBorder(16, 16, 16, 16));

        JPanel listHeader = new JPanel(new BorderLayout());
        listHeader.setOpaque(false);
        JLabel keysTitle = sectionTitle("Keys");
        keyCountLabel = new JLabel("Not loaded");
        keyCountLabel.setForeground(MUTED);
        keyCountLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        listHeader.add(keysTitle, BorderLayout.WEST);
        listHeader.add(keyCountLabel, BorderLayout.EAST);

        JPanel searchRow = new JPanel(new BorderLayout(8, 0));
        searchRow.setOpaque(false);
        searchField = new JTextField();
        searchField.putClientProperty("JTextField.placeholderText", "Filter keys...");
        JButton refresh = new JButton("Refresh");
        styleSecondary(refresh);
        refresh.addActionListener(e -> refreshKeys());
        searchRow.add(searchField, BorderLayout.CENTER);
        searchRow.add(refresh, BorderLayout.EAST);

        keyModel = new DefaultTableModel(new Object[]{"KEY", "TYPE"}, 0) {
            @Override public boolean isCellEditable(int row, int column) { return false; }
        };
        keyTable = new JTable(keyModel);
        keyTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        keyTable.setRowHeight(32);
        keyTable.setShowGrid(false);
        keyTable.setIntercellSpacing(new Dimension(0, 1));
        keyTable.setFillsViewportHeight(true);
        keyTable.getTableHeader().setReorderingAllowed(false);
        keyTable.setRowSorter(new javax.swing.table.TableRowSorter<>(keyModel));
        keyTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadSelectedKey();
        });

        JScrollPane tableScroll = new JScrollPane(keyTable);
        tableScroll.setBorder(BorderFactory.createEmptyBorder());
        tableScroll.getViewport().setBackground(PANEL);

        JPanel listTop = new JPanel(new BorderLayout(0, 12));
        listTop.setOpaque(false);
        listTop.add(listHeader, BorderLayout.NORTH);
        listTop.add(searchRow, BorderLayout.SOUTH);

        left.add(listTop, BorderLayout.NORTH);
        left.add(tableScroll, BorderLayout.CENTER);

        searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { filterKeys(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { filterKeys(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { filterKeys(); }
        });

        JPanel details = panel();
        details.setLayout(new BorderLayout(0, 16));
        details.setBorder(new EmptyBorder(20, 22, 20, 22));

        JPanel detailHead = new JPanel(new BorderLayout(12, 0));
        detailHead.setOpaque(false);
        detailHead.add(sectionTitle("Key details"), BorderLayout.WEST);

        keyMetadataLabel = new JLabel("Select a key to inspect its value and expiration.");
        keyMetadataLabel.setForeground(MUTED);
        keyMetadataLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        detailHead.add(keyMetadataLabel, BorderLayout.CENTER);

        JLabel typeBadge = new JLabel(" STRING ");
        typeBadge.setForeground(new Color(245, 145, 151));
        typeBadge.setBackground(new Color(76, 36, 43));
        typeBadge.setOpaque(true);
        typeBadge.setBorder(new EmptyBorder(5, 8, 5, 8));
        detailHead.add(typeBadge, BorderLayout.EAST);

        // The editor occupies the flexible center area, so it grows with the window.
        JPanel fields = new JPanel();
        fields.setOpaque(false);
        fields.setLayout(new BoxLayout(fields, BoxLayout.Y_AXIS));

        fields.add(fieldLabel("KEY"));
        keyField = new JTextField();
        keyField.setPreferredSize(new Dimension(300, 38));
        keyField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 38));
        keyField.setAlignmentX(Component.LEFT_ALIGNMENT);
        fields.add(keyField);
        fields.add(Box.createVerticalStrut(16));

        fields.add(fieldLabel("VALUE"));
        valueField = new JTextArea(8, 20);
        valueField.setLineWrap(true);
        valueField.setWrapStyleWord(true);
        valueField.setTabSize(4);
        valueField.setFont(new Font("Consolas", Font.PLAIN, 13));
        valueField.setBackground(new Color(17, 19, 24));
        valueField.setForeground(new Color(225, 228, 235));
        valueField.setCaretColor(Color.WHITE);
        valueField.setBorder(new EmptyBorder(12, 12, 12, 12));
        valueField.setToolTipText("Edit the value. Long values wrap automatically.");

        JScrollPane valueScroll = new JScrollPane(valueField);
        valueScroll.setPreferredSize(new Dimension(300, 260));
        valueScroll.setMinimumSize(new Dimension(200, 140));
        valueScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        valueScroll.setAlignmentX(Component.LEFT_ALIGNMENT);
        valueScroll.setBorder(BorderFactory.createLineBorder(new Color(58, 64, 76)));
        fields.add(valueScroll);

        JPanel footer = new JPanel();
        footer.setOpaque(false);
        footer.setLayout(new BoxLayout(footer, BoxLayout.Y_AXIS));

        JPanel ttlRow = new JPanel(new BorderLayout(12, 0));
        ttlRow.setOpaque(false);
        ttlRow.add(fieldLabel("TTL (SECONDS)"), BorderLayout.WEST);
        ttlField = new JTextField();
        ttlField.putClientProperty("JTextField.placeholderText", "-1 means no expiry");
        ttlField.setPreferredSize(new Dimension(180, 36));
        ttlField.setMaximumSize(new Dimension(260, 36));
        ttlRow.add(ttlField, BorderLayout.EAST);
        ttlRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        footer.add(ttlRow);
        footer.add(Box.createVerticalStrut(14));

        JPanel actionBar = new JPanel(new BorderLayout());
        actionBar.setOpaque(false);

        JLabel note = new JLabel("Values follow MiniRedis' line-based command syntax; spaces are not supported.");
        note.setForeground(MUTED);
        note.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        actionBar.add(note, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        JButton fetch = new JButton("Fetch");
        styleSecondary(fetch);
        fetch.addActionListener(e -> fetchSelectedKey());

        JButton delete = new JButton("Delete key");
        styleDanger(delete);
        delete.addActionListener(e -> deleteSelectedKey());

        JButton save = new JButton("Save changes");
        stylePrimary(save);
        save.addActionListener(e -> saveSelectedKey());

        actions.add(fetch);
        actions.add(delete);
        actions.add(save);
        actionBar.add(actions, BorderLayout.EAST);
        actionBar.setAlignmentX(Component.LEFT_ALIGNMENT);
        footer.add(actionBar);

        details.add(detailHead, BorderLayout.NORTH);
        details.add(fields, BorderLayout.CENTER);
        details.add(footer, BorderLayout.SOUTH);

        // A draggable split keeps the key list and details panel balanced at
        // different window sizes. The details side receives the remaining width.
        JSplitPane browserSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, details);
        browserSplit.setContinuousLayout(true);
        browserSplit.setOneTouchExpandable(true);
        browserSplit.setResizeWeight(0.34);
        browserSplit.setDividerSize(7);
        browserSplit.setBorder(BorderFactory.createEmptyBorder());
        browserSplit.setBackground(BG);
        browserSplit.setMinimumSize(new Dimension(700, 0));
        details.setMinimumSize(new Dimension(420, 0));

        page.add(browserSplit, BorderLayout.CENTER);
        SwingUtilities.invokeLater(() -> browserSplit.setDividerLocation(0.34));
        return page;
    }


    private JPanel buildAnalysis() {
        JPanel page = new JPanel(new BorderLayout(0, 15));
        page.setBackground(BG);
        page.setBorder(new EmptyBorder(18, 18, 18, 18));

        JPanel heading = new JPanel(new BorderLayout());
        heading.setOpaque(false);
        JPanel titleBlock = new JPanel();
        titleBlock.setOpaque(false);
        titleBlock.setLayout(new BoxLayout(titleBlock, BoxLayout.Y_AXIS));
        titleBlock.add(sectionTitle("Database analysis"));
        JLabel hint = new JLabel("Live overview of keys, storage and JVM memory");
        hint.setForeground(MUTED);
        hint.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        titleBlock.add(Box.createVerticalStrut(4));
        titleBlock.add(hint);

        JButton refresh = new JButton("↻  Refresh analysis");
        stylePrimary(refresh);
        refresh.addActionListener(e -> refreshAnalysis());
        heading.add(titleBlock, BorderLayout.WEST);
        heading.add(refresh, BorderLayout.EAST);

        JPanel cards = new JPanel(new GridLayout(1, 4, 12, 0));
        cards.setOpaque(false);
        statKeysValue = addStatCard(cards, "TOTAL KEYS", "—");
        statPersistentValue = addStatCard(cards, "PERSISTENT KEYS", "—");
        statExpiringValue = addStatCard(cards, "EXPIRING KEYS", "—");
        statStorageValue = addStatCard(cards, "DATABASE FILE", "—");

        // Key distribution: chart on the left, detailed figures on the right.
        JPanel keyPanel = panel();
        keyPanel.setLayout(new BorderLayout(0, 14));
        keyPanel.setBorder(new EmptyBorder(17, 18, 17, 18));

        JPanel keyHeader = new JPanel(new BorderLayout());
        keyHeader.setOpaque(false);
        JPanel keyTitles = new JPanel();
        keyTitles.setOpaque(false);
        keyTitles.setLayout(new BoxLayout(keyTitles, BoxLayout.Y_AXIS));
        keyTitles.add(sectionTitle("Key distribution"));
        JLabel keySubtitle = new JLabel("Persistent vs expiring keys");
        keySubtitle.setForeground(MUTED);
        keySubtitle.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        keyTitles.add(Box.createVerticalStrut(4));
        keyTitles.add(keySubtitle);
        JLabel liveBadge = new JLabel("LIVE");
        liveBadge.setForeground(new Color(130, 210, 165));
        liveBadge.setFont(new Font("Segoe UI", Font.BOLD, 10));
        keyHeader.add(keyTitles, BorderLayout.WEST);
        keyHeader.add(liveBadge, BorderLayout.EAST);

        keyCompositionChart = new KeyCompositionChart();
        keyCompositionChart.setPreferredSize(new Dimension(260, 220));

        JPanel keyBreakdown = new JPanel();
        keyBreakdown.setOpaque(false);
        keyBreakdown.setBorder(new EmptyBorder(8, 8, 8, 4));
        keyBreakdown.setLayout(new BoxLayout(keyBreakdown, BoxLayout.Y_AXIS));

        JLabel breakdownTitle = new JLabel("KEY STATISTICS");
        breakdownTitle.setForeground(MUTED);
        breakdownTitle.setFont(new Font("Segoe UI", Font.BOLD, 10));
        keyBreakdown.add(breakdownTitle);
        keyBreakdown.add(Box.createVerticalStrut(18));

        JPanel persistentRow = new JPanel(new BorderLayout());
        persistentRow.setOpaque(false);
        JLabel persistentName = new JLabel("●  Persistent keys");
        persistentName.setForeground(new Color(225, 228, 235));
        persistentName.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        persistentPercentLabel = new JLabel("—");
        persistentPercentLabel.setForeground(Color.WHITE);
        persistentPercentLabel.setFont(new Font("Segoe UI", Font.BOLD, 19));
        persistentRow.add(persistentName, BorderLayout.WEST);
        persistentRow.add(persistentPercentLabel, BorderLayout.EAST);
        keyBreakdown.add(persistentRow);

        persistentCountLabel = new JLabel("— keys · no expiration");
        persistentCountLabel.setForeground(MUTED);
        persistentCountLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        keyBreakdown.add(Box.createVerticalStrut(3));
        keyBreakdown.add(persistentCountLabel);
        keyBreakdown.add(Box.createVerticalStrut(18));

        JPanel expiringRow = new JPanel(new BorderLayout());
        expiringRow.setOpaque(false);
        JLabel expiringName = new JLabel("●  Expiring keys");
        expiringName.setForeground(new Color(225, 228, 235));
        expiringName.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        expiringPercentLabel = new JLabel("—");
        expiringPercentLabel.setForeground(Color.WHITE);
        expiringPercentLabel.setFont(new Font("Segoe UI", Font.BOLD, 19));
        expiringRow.add(expiringName, BorderLayout.WEST);
        expiringRow.add(expiringPercentLabel, BorderLayout.EAST);
        keyBreakdown.add(expiringRow);

        expiringCountLabel = new JLabel("— keys · TTL enabled");
        expiringCountLabel.setForeground(MUTED);
        expiringCountLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        keyBreakdown.add(Box.createVerticalStrut(3));
        keyBreakdown.add(expiringCountLabel);
        keyBreakdown.add(Box.createVerticalStrut(20));

        JPanel ratioBar = new JPanel(new GridLayout(1, 2, 2, 0));
        ratioBar.setOpaque(false);
        ratioBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 12));
        ratioBar.setPreferredSize(new Dimension(220, 12));
        ratioBar.add(new JPanel() {{ setBackground(ACCENT); }});
        ratioBar.add(new JPanel() {{ setBackground(new Color(76, 150, 210)); }});
        keyBreakdown.add(ratioBar);

        JPanel keyContent = new JPanel(new GridLayout(1, 2, 12, 0));
        keyContent.setOpaque(false);
        keyContent.add(keyCompositionChart);
        keyContent.add(keyBreakdown);
        keyPanel.add(keyHeader, BorderLayout.NORTH);
        keyPanel.add(keyContent, BorderLayout.CENTER);

        // Storage/runtime measurements remain distinct: file size is not RAM usage.
        JPanel storagePanel = panel();
        storagePanel.setLayout(new BoxLayout(storagePanel, BoxLayout.Y_AXIS));
        storagePanel.setBorder(new EmptyBorder(17, 18, 17, 18));
        storagePanel.add(sectionTitle("Storage & runtime"));
        storagePanel.add(Box.createVerticalStrut(15));

        storagePanel.add(fieldLabel("DATABASE FILE ON DISK"));
        storageDetailLabel = new JLabel("Waiting for statistics...");
        storageDetailLabel.setForeground(Color.WHITE);
        storageDetailLabel.setFont(new Font("Segoe UI", Font.BOLD, 23));
        storagePanel.add(storageDetailLabel);
        JLabel storageNote = new JLabel("Append-only file; may include historical records");
        storageNote.setForeground(MUTED);
        storageNote.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        storagePanel.add(Box.createVerticalStrut(4));
        storagePanel.add(storageNote);
        storagePanel.add(Box.createVerticalStrut(18));

        storagePanel.add(fieldLabel("JVM HEAP USED"));
        heapValueLabel = new JLabel("—");
        heapValueLabel.setForeground(Color.WHITE);
        heapValueLabel.setFont(new Font("Segoe UI", Font.BOLD, 19));
        storagePanel.add(heapValueLabel);
        heapDetailLabel = new JLabel("Used / maximum heap");
        heapDetailLabel.setForeground(MUTED);
        heapDetailLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        storagePanel.add(heapDetailLabel);
        storagePanel.add(Box.createVerticalStrut(7));

        JProgressBar heapBar = new JProgressBar(0, 100);
        heapBar.setName("heapUsageBar");
        heapBar.setStringPainted(false);
        heapBar.setForeground(new Color(76, 150, 210));
        heapBar.setBackground(PANEL_ALT);
        heapBar.setBorderPainted(false);
        heapBar.setPreferredSize(new Dimension(200, 8));
        heapBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 8));
        storagePanel.add(heapBar);
        storagePanel.add(Box.createVerticalStrut(18));

        storagePanel.add(fieldLabel("PROCESS WORKING SET"));
        processRamValueLabel = new JLabel("Not measured");
        processRamValueLabel.setForeground(Color.WHITE);
        processRamValueLabel.setFont(new Font("Segoe UI", Font.BOLD, 19));
        storagePanel.add(processRamValueLabel);
        processRamDetailLabel = new JLabel("Physical RAM resident for the Java process");
        processRamDetailLabel.setForeground(MUTED);
        processRamDetailLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        storagePanel.add(processRamDetailLabel);
        storagePanel.add(Box.createVerticalGlue());

        // A separate explanatory panel makes the large-dataset experiment visible
        // without presenting disk bytes and heap bytes as interchangeable capacity.
        JPanel capacityPanel = panel();
        capacityPanel.setLayout(new BoxLayout(capacityPanel, BoxLayout.Y_AXIS));
        capacityPanel.setBorder(new EmptyBorder(15, 18, 15, 18));
        capacityPanel.add(sectionTitle("Large dataset demonstration"));
        capacityPanel.add(Box.createVerticalStrut(9));
        capacitySummaryLabel = new JLabel("Database file vs configured JVM heap");
        capacitySummaryLabel.setForeground(Color.WHITE);
        capacitySummaryLabel.setFont(new Font("Segoe UI", Font.BOLD, 16));
        capacityPanel.add(capacitySummaryLabel);
        capacityPanel.add(Box.createVerticalStrut(5));
        capacityDetailLabel = new JLabel("Disk-backed values are stored in the data file; the in-memory index still uses RAM.");
        capacityDetailLabel.setForeground(MUTED);
        capacityDetailLabel.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        capacityPanel.add(capacityDetailLabel);

        JPanel topPanels = new JPanel(new GridLayout(1, 2, 14, 0));
        topPanels.setOpaque(false);
        topPanels.add(keyPanel);
        topPanels.add(storagePanel);

        JPanel body = new JPanel(new BorderLayout(0, 13));
        body.setOpaque(false);
        body.add(cards, BorderLayout.NORTH);

        JPanel lower = new JPanel(new BorderLayout(0, 13));
        lower.setOpaque(false);
        lower.add(topPanels, BorderLayout.CENTER);
        lower.add(capacityPanel, BorderLayout.SOUTH);
        body.add(lower, BorderLayout.CENTER);

        page.add(heading, BorderLayout.NORTH);
        page.add(body, BorderLayout.CENTER);

        heapUsageBar = findProgressBar(storagePanel);
        SwingUtilities.invokeLater(this::refreshAnalysis);
        return page;
    }

    private JProgressBar heapUsageBar;

    private JProgressBar findProgressBar(Container parent) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JProgressBar) return (JProgressBar) component;
            if (component instanceof Container) {
                JProgressBar found = findProgressBar((Container) component);
                if (found != null) return found;
            }
        }
        return null;
    }

    private JLabel addStatCard(JPanel parent, String title, String initialValue) {
        JPanel card = panel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(16, 16, 16, 16));

        JLabel caption = new JLabel(title);
        caption.setForeground(MUTED);
        caption.setFont(new Font("Segoe UI", Font.BOLD, 10));

        JLabel value = new JLabel(initialValue);
        value.setForeground(Color.WHITE);
        value.setFont(new Font("Segoe UI", Font.BOLD, 25));
        value.setBorder(new EmptyBorder(12, 0, 0, 0));

        card.add(caption);
        card.add(value);
        parent.add(card);
        return value;
    }

    private void refreshAnalysis() {
        if (statKeysValue == null) return;

        statKeysValue.setText("Loading...");
        refreshHeapStats();

        runCommand("STATS", response -> {
            if (response.startsWith("ERROR:")) {
                statKeysValue.setText("Unavailable");
                statPersistentValue.setText("—");
                statExpiringValue.setText("—");
                statStorageValue.setText("—");
                storageDetailLabel.setText("Unavailable");
                keyCompositionChart.setValues(0, 0);
                persistentPercentLabel.setText("—");
                expiringPercentLabel.setText("—");
                persistentCountLabel.setText("—");
                expiringCountLabel.setText("—");
                capacitySummaryLabel.setText("Statistics unavailable");
                capacityDetailLabel.setText("Reconnect to MiniRedis and refresh analysis.");
                return;
            }

            try {
                java.util.Map<String, Long> values = new java.util.HashMap<>();
                for (String part : response.split(";")) {
                    String[] pair = part.split("=", 2);
                    if (pair.length == 2) values.put(pair[0], Long.parseLong(pair[1]));
                }

                long total = values.get("keys");
                long persistent = values.get("persistent");
                long expiring = values.get("expiring");
                long bytes = values.get("storageBytes");

                statKeysValue.setText(String.format("%,d", total));
                statPersistentValue.setText(String.format("%,d", persistent));
                statExpiringValue.setText(String.format("%,d", expiring));
                statStorageValue.setText(formatBytes(bytes));
                storageDetailLabel.setText(formatBytes(bytes));
                keyCompositionChart.setValues(persistent, expiring);

                double persistentPct = total == 0 ? 0 : 100.0 * persistent / total;
                double expiringPct = total == 0 ? 0 : 100.0 * expiring / total;
                persistentPercentLabel.setText(String.format("%.1f%%", persistentPct));
                expiringPercentLabel.setText(String.format("%.1f%%", expiringPct));
                persistentCountLabel.setText(String.format("%,d keys · no expiration", persistent));
                expiringCountLabel.setText(String.format("%,d keys · TTL enabled", expiring));

                long maxHeap = Runtime.getRuntime().maxMemory();
                capacitySummaryLabel.setText(formatBytes(bytes) + " on disk  ·  "
                        + formatBytes(maxHeap) + " maximum JVM heap");
                capacityDetailLabel.setText(bytes > maxHeap
                        ? "The data file is larger than the configured Java heap. Values remain disk-backed; the key index still occupies RAM."
                        : "Disk file size and JVM heap are different measurements. The key index and fetched values still occupy RAM.");
            } catch (Exception ex) {
                statKeysValue.setText("Invalid response");
                statPersistentValue.setText("—");
                statExpiringValue.setText("—");
                statStorageValue.setText("—");
                storageDetailLabel.setText("Invalid statistics response");
                keyCompositionChart.setValues(0, 0);
            }
        });
    }

    private void refreshHeapStats() {
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        long maximum = runtime.maxMemory();
        heapValueLabel.setText(formatBytes(used));
        heapDetailLabel.setText(formatBytes(used) + " used  /  " + formatBytes(maximum) + " maximum");
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format("%.2f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.2f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private class KeyCompositionChart extends JPanel {
        private long persistent;
        private long expiring;

        KeyCompositionChart() {
            setOpaque(false);
        }

        void setValues(long persistent, long expiring) {
            this.persistent = Math.max(0, persistent);
            this.expiring = Math.max(0, expiring);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            long total = persistent + expiring;
            int diameter = Math.min(190, Math.min(getHeight() - 30,
                    Math.max(125, getWidth() / 3)));
            diameter = Math.max(110, diameter);
            int x = 18;
            int y = Math.max(8, (getHeight() - diameter) / 2);

            // Donut
            g.setStroke(new BasicStroke(21, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(55, 60, 72));
            g.drawArc(x, y, diameter, diameter, 90, -360);
            if (total > 0) {
                int persistentAngle = (int) Math.round(360.0 * persistent / total);
                g.setColor(ACCENT);
                g.drawArc(x, y, diameter, diameter, 90, -persistentAngle);
                if (expiring > 0) {
                    g.setColor(new Color(76, 150, 210));
                    g.drawArc(x, y, diameter, diameter, 90 - persistentAngle,
                            -(360 - persistentAngle));
                }
            }

            String totalText = String.format("%,d", total);
            g.setFont(new Font("Segoe UI", Font.BOLD, 19));
            g.setColor(Color.WHITE);
            FontMetrics fm = g.getFontMetrics();
            g.drawString(totalText, x + (diameter - fm.stringWidth(totalText)) / 2,
                    y + diameter / 2 + 2);
            String centerCaption = "TOTAL KEYS";
            g.setFont(new Font("Segoe UI", Font.BOLD, 8));
            g.setColor(MUTED);
            fm = g.getFontMetrics();
            g.drawString(centerCaption, x + (diameter - fm.stringWidth(centerCaption)) / 2,
                    y + diameter / 2 + 18);

            // Legend and exact values
            int legendX = x + diameter + 28;
            int legendY = y + diameter / 2 - 27;
            g.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            g.setColor(ACCENT);
            g.fillRoundRect(legendX, legendY - 8, 10, 10, 3, 3);
            g.setColor(new Color(220, 224, 232));
            g.drawString("Persistent", legendX + 17, legendY);
            g.setFont(new Font("Segoe UI", Font.BOLD, 12));
            g.drawString(String.format("%,d", persistent), legendX + 17, legendY + 17);
            g.setFont(new Font("Segoe UI", Font.PLAIN, 10));
            g.setColor(MUTED);
            g.drawString(total == 0 ? "0.0%" :
                    String.format("%.1f%%", 100.0 * persistent / total),
                    legendX + 17, legendY + 31);

            int secondY = legendY + 62;
            g.setColor(new Color(76, 150, 210));
            g.fillRoundRect(legendX, secondY - 8, 10, 10, 3, 3);
            g.setColor(new Color(220, 224, 232));
            g.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            g.drawString("Expiring", legendX + 17, secondY);
            g.setFont(new Font("Segoe UI", Font.BOLD, 12));
            g.drawString(String.format("%,d", expiring), legendX + 17, secondY + 17);
            g.setFont(new Font("Segoe UI", Font.PLAIN, 10));
            g.setColor(MUTED);
            g.drawString(total == 0 ? "0.0%" :
                    String.format("%.1f%%", 100.0 * expiring / total),
                    legendX + 17, secondY + 31);

            // Extra insight fills the previously unused right-hand area.
            int insightX = legendX + 100;
            int available = getWidth() - insightX - 12;
            if (available >= 105) {
                int top = Math.max(22, y + 12);
                g.setColor(new Color(58, 64, 76));
                g.drawLine(insightX - 14, top - 8, insightX - 14,
                        Math.min(getHeight() - 18, top + 155));

                g.setColor(MUTED);
                g.setFont(new Font("Segoe UI", Font.BOLD, 9));
                g.drawString("KEY LIFECYCLE", insightX, top + 2);

                double persistentPct = total == 0 ? 0 : 100.0 * persistent / total;
                double expiringPct = total == 0 ? 0 : 100.0 * expiring / total;

                g.setColor(Color.WHITE);
                g.setFont(new Font("Segoe UI", Font.BOLD, 21));
                g.drawString(String.format("%.1f%%", persistentPct), insightX, top + 36);
                g.setColor(MUTED);
                g.setFont(new Font("Segoe UI", Font.PLAIN, 10));
                g.drawString("have no expiry", insightX, top + 52);

                int barWidth = Math.max(80, available - 4);
                int barY = top + 68;
                g.setColor(new Color(55, 60, 72));
                g.fillRoundRect(insightX, barY, barWidth, 8, 5, 5);
                if (total > 0) {
                    int persistentWidth = (int) Math.round(barWidth * persistent / (double) total);
                    g.setColor(ACCENT);
                    g.fillRoundRect(insightX, barY, persistentWidth, 8, 5, 5);
                    if (persistentWidth < barWidth) {
                        g.setColor(new Color(76, 150, 210));
                        g.fillRoundRect(insightX + persistentWidth, barY,
                                barWidth - persistentWidth, 8, 5, 5);
                    }
                }

                g.setColor(new Color(220, 224, 232));
                g.setFont(new Font("Segoe UI", Font.BOLD, 12));
                g.drawString(String.format("%,d expiring", expiring), insightX, top + 103);
                g.setColor(MUTED);
                g.setFont(new Font("Segoe UI", Font.PLAIN, 10));
                g.drawString(String.format("%.1f%% of all keys", expiringPct),
                        insightX, top + 119);
                g.drawString("TTL controls key lifetime.", insightX, top + 145);
            }

            g.dispose();
        }
    }

    private JPanel buildWorkbench() {
        JPanel page = panel();
        page.setLayout(new BorderLayout(0, 14));
        page.setBorder(new EmptyBorder(20, 20, 20, 20));

        JLabel heading = sectionTitle("Command workbench");
        JLabel hint = new JLabel("Run a MiniRedis command against localhost:6379");
        hint.setForeground(MUTED);
        hint.setFont(new Font("Segoe UI", Font.PLAIN, 12));

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setOpaque(false);
        top.add(heading, BorderLayout.NORTH);
        top.add(hint, BorderLayout.SOUTH);

        workbenchOutput = outputArea();
        workbenchCommand = new JTextField();
        workbenchCommand.putClientProperty("JTextField.placeholderText",
                "e.g. SET city Dehradun  |  GET city  |  TTL city");
        JButton execute = new JButton("Execute");
        stylePrimary(execute);
        execute.addActionListener(e -> executeWorkbench());
        workbenchCommand.addActionListener(e -> executeWorkbench());

        JPanel commandRow = new JPanel(new BorderLayout(8, 0));
        commandRow.setOpaque(false);
        commandRow.add(workbenchCommand, BorderLayout.CENTER);
        commandRow.add(execute, BorderLayout.EAST);

        page.add(top, BorderLayout.NORTH);
        page.add(new JScrollPane(workbenchOutput), BorderLayout.CENTER);
        page.add(commandRow, BorderLayout.SOUTH);
        return page;
    }

    private JPanel buildCli() {
        JPanel page = panel();
        page.setLayout(new BorderLayout(0, 12));
        page.setBorder(new EmptyBorder(18, 18, 18, 18));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(sectionTitle("MiniRedis CLI"), BorderLayout.WEST);
        JLabel status = new JLabel("Line-based TCP terminal");
        status.setForeground(MUTED);
        status.setFont(new Font("Segoe UI", Font.PLAIN, 11));
        header.add(status, BorderLayout.EAST);

        cliOutput = outputArea();
        cliOutput.setFont(new Font("Consolas", Font.PLAIN, 13));
        cliOutput.setText("MiniRedis interactive console\\nType HELP only if supported by your server, or enter a command.\\n\\n");

        cliCommand = new JTextField();
        cliCommand.putClientProperty("JTextField.placeholderText", "MiniRedis> ");
        cliCommand.setFont(new Font("Consolas", Font.PLAIN, 13));
        cliCommand.addActionListener(e -> executeCli());

        page.add(header, BorderLayout.NORTH);
        page.add(new JScrollPane(cliOutput), BorderLayout.CENTER);
        page.add(cliCommand, BorderLayout.SOUTH);
        return page;
    }

    private JPanel panel() {
        JPanel p = new JPanel();
        p.setBackground(PANEL);
        p.setBorder(BorderFactory.createLineBorder(new Color(48, 52, 61)));
        return p;
    }

    private JLabel sectionTitle(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(Color.WHITE);
        label.setFont(new Font("Segoe UI", Font.BOLD, 16));
        return label;
    }

    private JLabel fieldLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(MUTED);
        label.setFont(new Font("Segoe UI", Font.BOLD, 10));
        label.setBorder(new EmptyBorder(0, 0, 6, 0));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private JTextArea outputArea() {
        JTextArea area = new JTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setBackground(new Color(17, 19, 24));
        area.setForeground(new Color(220, 224, 232));
        area.setCaretColor(Color.WHITE);
        area.setBorder(new EmptyBorder(12, 12, 12, 12));
        return area;
    }

    private void stylePrimary(JButton b) {
        b.setBackground(ACCENT);
        b.setForeground(Color.WHITE);
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(9, 15, 9, 15));
    }

    private void styleSecondary(JButton b) {
        b.setBackground(PANEL_ALT);
        b.setForeground(new Color(225, 228, 235));
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(8, 12, 8, 12));
    }

    private void styleDanger(JButton b) {
        b.setBackground(new Color(91, 39, 45));
        b.setForeground(new Color(255, 190, 194));
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(9, 15, 9, 15));
    }

    private void connectAsync() {
        setStatus("● Connecting", new Color(238, 190, 85));
        network.submit(() -> {
            try {
                closeSocket();
                socket = new Socket(HOST, PORT);
                socket.setTcpNoDelay(true);
                input = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                output = new PrintWriter(new OutputStreamWriter(
                        socket.getOutputStream(), StandardCharsets.UTF_8), true);
                String greeting = input.readLine();
                connected.set(true);
                SwingUtilities.invokeLater(() -> {
                    setStatus("● Connected", new Color(105, 210, 145));
                    appendWorkbench("CONNECT", greeting == null ? "Connected" : greeting);
                    refreshKeys();
                });
            } catch (Exception ex) {
                connected.set(false);
                closeSocket();
                SwingUtilities.invokeLater(() -> setStatus("● Disconnected", new Color(235, 105, 110)));
                SwingUtilities.invokeLater(() -> appendWorkbench("CONNECT", ex.getMessage()));
            }
        });
    }

    private void setStatus(String text, Color color) {
        if (connectionStatus != null) {
            connectionStatus.setText(text);
            connectionStatus.setForeground(color);
        }
    }

    private String request(String command) throws IOException {
        if (!connected.get() || socket == null || socket.isClosed() || output == null || input == null) {
            throw new IOException("Not connected. Use Reconnect first.");
        }
        output.println(command);
        String response = input.readLine();
        if (response == null) {
            connected.set(false);
            throw new IOException("Server closed the connection.");
        }
        return response;
    }

    private void runCommand(String command, java.util.function.Consumer<String> onSuccess) {
        network.submit(() -> {
            try {
                String response = request(command);
                SwingUtilities.invokeLater(() -> onSuccess.accept(response));
            } catch (Exception ex) {
                connected.set(false);
                SwingUtilities.invokeLater(() -> {
                    setStatus("● Disconnected", new Color(235, 105, 110));
                    onSuccess.accept("ERROR: " + ex.getMessage());
                });
            }
        });
    }

    private void refreshKeys() {
        if (keyModel == null) return;
        keyCountLabel.setText("Loading...");
        runCommand("KEYS", response -> {
            if (response.startsWith("ERROR:")) {
                keyCountLabel.setText("Unavailable");
                appendWorkbench("KEYS", response);
                return;
            }
            List<String> keys = parseKeys(response);
            keyModel.setRowCount(0);
            for (String key : keys) keyModel.addRow(new Object[]{key, "String"});
            keyCountLabel.setText(keys.size() + " keys");
            filterKeys();
        });
    }

    private List<String> parseKeys(String response) {
        String text = response == null ? "" : response.trim();
        if (text.isEmpty() || text.equals("(nil)") || text.equals("[]")) return new ArrayList<>();
        if (text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length() - 1).trim();
        }
        List<String> keys = new ArrayList<>();
        // Current MiniRedis KEYS output is a comma-separated collection representation.
        for (String part : text.split(",\\s*")) {
            String key = part.trim();
            if (!key.isEmpty()) keys.add(key);
        }
        return keys;
    }

    private void filterKeys() {
        if (keyTable == null || searchField == null) return;
        String filter = searchField.getText().trim().toLowerCase();
        RowFilter<DefaultTableModel, Integer> rowFilter = filter.isEmpty()
                ? null : new RowFilter<>() {
                    @Override public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> entry) {
                        return entry.getStringValue(0).toLowerCase().contains(filter);
                    }
                };
        ((javax.swing.table.TableRowSorter<DefaultTableModel>) keyTable.getRowSorter()).setRowFilter(rowFilter);
    }

    private void loadSelectedKey() {
        int viewRow = keyTable.getSelectedRow();
        if (viewRow < 0) return;
        int row = keyTable.convertRowIndexToModel(viewRow);
        String key = String.valueOf(keyModel.getValueAt(row, 0));
        keyField.setText(key);
        fetchSelectedKey();
    }

    private void fetchSelectedKey() {
        String key = keyField.getText().trim();
        if (key.isEmpty()) return;
        runCommand("GET " + key, value -> {
            if (!value.startsWith("ERROR:")) valueField.setText(value.equals("(nil)") ? "" : value);
        });
        runCommand("TTL " + key, ttl -> {
            if (!ttl.startsWith("ERROR:")) {
                ttlField.setText(ttl);
                if (keyMetadataLabel != null) {
                    keyMetadataLabel.setText("STRING  •  " +
                            ("-1".equals(ttl) ? "Persistent · no expiration" :
                             "-2".equals(ttl) ? "Key not found" : "Expires in " + ttl + " seconds"));
                }
            }
        });
    }

    private void saveSelectedKey() {
        String key = keyField.getText().trim();
        String value = valueField.getText();
        String ttl = ttlField.getText().trim();
        if (key.isEmpty()) {
            showError("Enter a key first.");
            return;
        }
        if (value.isEmpty()) {
            showError("Value cannot be empty in the current SET command syntax.");
            return;
        }
        if (key.contains(" ") || value.contains(" ")) {
            showError("The current MiniRedis parser splits commands on spaces. Keys and values must not contain spaces.");
            return;
        }
        String command = "SET " + key + " " + value;
        if (!ttl.isEmpty() && !ttl.equals("-1")) {
            try {
                long seconds = Long.parseLong(ttl);
                if (seconds > 0) command += " EX " + seconds;
            } catch (NumberFormatException ex) {
                showError("TTL must be a number, -1, or blank.");
                return;
            }
        }
        final String commandToRun = command;
        runCommand(commandToRun, response -> {
            appendWorkbench(commandToRun, response);
            refreshKeys();
        });
    }

    private void deleteSelectedKey() {
        String key = keyField.getText().trim();
        if (key.isEmpty()) {
            showError("Select or enter a key first.");
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
                "Delete key '" + key + "'?", "Confirm delete", JOptionPane.YES_NO_OPTION);
        if (choice != JOptionPane.YES_OPTION) return;
        runCommand("DEL " + key, response -> {
            appendWorkbench("DEL " + key, response);
            keyField.setText("");
            valueField.setText("");
            ttlField.setText("");
            if (keyMetadataLabel != null) keyMetadataLabel.setText("Key deleted.");
            refreshKeys();
        });
    }

    private void executeWorkbench() {
        String command = workbenchCommand.getText().trim();
        if (command.isEmpty()) return;
        workbenchCommand.setText("");
        runCommand(command, response -> {
            appendWorkbench(command, response);
            if (command.equalsIgnoreCase("KEYS") || command.toUpperCase().startsWith("SET ")
                    || command.toUpperCase().startsWith("DEL ")) refreshKeys();
        });
    }

    private void executeCli() {
        String command = cliCommand.getText().trim();
        if (command.isEmpty()) return;
        cliCommand.setText("");
        cliOutput.append("MiniRedis> " + command + "\n");
        runCommand(command, response -> {
            cliOutput.append(response + "\n\n");
            cliOutput.setCaretPosition(cliOutput.getDocument().getLength());
        });
    }

    private void appendWorkbench(String command, String response) {
        if (workbenchOutput != null) {
            workbenchOutput.append("MiniRedis> " + command + "\n" + response + "\n\n");
            workbenchOutput.setCaretPosition(workbenchOutput.getDocument().getLength());
        }
        if (cliOutput != null && command.equals("CONNECT")) {
            cliOutput.append(response + "\n");
        }
    }

    private void showError(String message) {
        JOptionPane.showMessageDialog(this, message, "MiniRedis", JOptionPane.WARNING_MESSAGE);
    }

    private void closeSocket() {
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
        socket = null;
        input = null;
        output = null;
    }

    private void shutdown() {
        connected.set(false);
        network.submit(this::closeSocket);
        network.shutdown();
        dispose();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                FlatDarkLaf.setup();
            } catch (Exception ignored) {
                // Fall back to the platform Swing look and feel.
            }
            MiniRedisGUI gui = new MiniRedisGUI();
            gui.setVisible(true);
        });
    }
}
