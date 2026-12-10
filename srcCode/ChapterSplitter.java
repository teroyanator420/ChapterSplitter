/**
 * ChapterSplitter v1.0 — Multi-Threaded Audiobook Chapter Splitter
 * Author:  Troy Rinier / Gemini (11/22/26)
 * Runtime: Java 17+ (Swing/AWT) + FFmpeg & ffprobe on system PATH
 *
 * Architecture:
 *  - Borderless Swing UI with edge-resizing, drag/snap, and dark/light themes
 *  - Batch file queue with multi-file browse and OS drag-and-drop support
 *  - Fast input-seeking FFmpeg export (-ss/-to before -i) parallelized across CPU cores
 *  - Persistent user preferences stored in ChapterSplitter.ini
 */

// Swing UI & Table Models
import javax.swing.*;
import javax.swing.table.*;
import javax.swing.text.*;

// AWT Layout, Events & Drag-and-Drop
import java.awt.*;
import java.awt.datatransfer.*;
import java.awt.dnd.*;
import java.awt.event.*;

// I/O & Filesystem
import java.io.*;
import java.nio.file.*;

// Utilities, Regex & Concurrency
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.regex.*;

public class ChapterSplitter extends JFrame {

    // === APPLICATION STATE & CONCURRENCY ===
    private File inputFile;
    private boolean darkMode = true;
    private SwingWorker<Void, String> activeWorker;
    private final List<Process> activeProcesses = Collections.synchronizedList(new ArrayList<>());

    // === TOP BAR CONTROLS ===
    private final JTextField fileField = new JTextField();
    private final JTextField outDirField = new JTextField();
    private final JButton themeBtn = new JButton("LIGHT MODE");

    // === BATCH QUEUE & CHAPTER TABLE ===
    private final DefaultListModel<File> queueModel = new DefaultListModel<>();
    private final JList<File> queueList = new JList<>(queueModel);
    private final JButton clearQueueBtn = new JButton("CLEAR QUEUE");
    private final JButton selectAllBtn = new JButton("ALL");
    private final JButton selectNoneBtn = new JButton("NONE");
    private final DefaultTableModel tableModel = new DefaultTableModel(
        new Object[]{"Split", "#", "Start", "End", "Title"}, 0
    ) {
        @Override public Class<?> getColumnClass(int col) { return col == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int col) { return col == 0 || col == 4; }
    };
    private final JTable chapterTable = new JTable(tableModel);
    private final JTextArea logArea = new JTextArea();

    // === BOTTOM BAR & EXPORT CONTROLS ===
    private final JComboBox<String> formatBox = new JComboBox<>(new String[]{
        "Original (Copy)", "M4A (AAC)", "MP3", "FLAC", "OGG", "WAV"
    });
    private final JComboBox<String> bitrateBox = new JComboBox<>(new String[]{
        "128k", "192k", "256k", "320k"
    });
    private final JCheckBox coverCheck = new JCheckBox("Extract cover.jpg", true);
    private final JButton coverBtn = new JButton("COVER");
    private final JButton cancelBtn = new JButton("CANCEL");
    private final JButton splitQueueBtn = new JButton("SPLIT QUEUE");
    private final JButton splitBtn = new JButton("SPLIT CHAPTERS");
    private final JProgressBar progressBar = new JProgressBar(0, 100);
    
	// =========================================================================
    // CONSTRUCTOR (Startup & Layout Table of Contents)
    // =========================================================================
    public ChapterSplitter() {
        super("ChapterSplitter");
        setUndecorated(true);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(800, 600);
        setMinimumSize(new Dimension(640, 480));
        setResizable(true);
        setLayout(new BorderLayout(6, 6));

        add(buildTopBar(), BorderLayout.NORTH);
        add(buildCenterWorkspace(), BorderLayout.CENTER);
        add(buildBottomBar(), BorderLayout.SOUTH);

        registerHotkeys();
        enableDragDrop();
        enableBorderlessResize();

        boolean hasBounds = loadConfig();
        applyTheme();
        updateBitrateState();
        if (!hasBounds) setLocationRelativeTo(null);

        // Persist settings on Alt+F4 or taskbar close, then verify FFmpeg availability
        Runtime.getRuntime().addShutdownHook(new Thread(this::saveConfig));
        checkDependencies();
    }

    // =========================================================================
    // UI BUILDERS
    // =========================================================================
    private JPanel buildTopBar() {
        JPanel top = new JPanel(new GridLayout(2, 1, 4, 4));
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));

        // Source file row + window controls
        fileField.setEditable(false);
        JButton browseBtn = new JButton("LOAD FILE");
        browseBtn.addActionListener(e -> chooseFile());
        themeBtn.addActionListener(e -> { darkMode = !darkMode; applyTheme(); });
        JButton aboutBtn = new JButton("ABOUT");
        aboutBtn.addActionListener(e -> showAboutDialog(false));
        JButton minBtn = new JButton("_");
        minBtn.addActionListener(e -> setState(JFrame.ICONIFIED));
        JButton exitBtn = new JButton("X");
        exitBtn.addActionListener(e -> confirmExit());

        JPanel inBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        inBtns.add(browseBtn); inBtns.add(themeBtn); inBtns.add(aboutBtn);
        inBtns.add(minBtn);    inBtns.add(exitBtn);

        JPanel inRow = new JPanel(new BorderLayout(4, 0));
        inRow.add(new JLabel("SRC: "), BorderLayout.WEST);
        inRow.add(fileField, BorderLayout.CENTER);
        inRow.add(inBtns, BorderLayout.EAST);

        // Output directory row + folder launcher
        JButton outBtn = new JButton("OUT DIR");
        outBtn.addActionListener(e -> chooseOutDir());
        JButton openOutBtn = new JButton("OPEN");
        openOutBtn.addActionListener(e -> {
            try {
                File dir = new File(outDirField.getText().trim());
                if (dir.exists()) Desktop.getDesktop().open(dir);
                else logArea.append("Output folder does not exist yet.\n");
            } catch (Exception ex) { logArea.append("Error opening folder: " + ex.getMessage() + "\n"); }
        });

        JPanel outBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        outBtns.add(outBtn); outBtns.add(openOutBtn);

        JPanel outRow = new JPanel(new BorderLayout(4, 0));
        outRow.add(new JLabel("OUT: "), BorderLayout.WEST);
        outRow.add(outDirField, BorderLayout.CENTER);
        outRow.add(outBtns, BorderLayout.EAST);

        top.add(inRow);
        top.add(outRow);
        attachWindowDrag(top);
        return top;
    }

    private JSplitPane buildCenterWorkspace() {
        // Chapter table & selection toolbar
        chapterTable.setRowHeight(28);
        chapterTable.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
        chapterTable.getTableHeader().setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
        chapterTable.getColumnModel().getColumn(0).setMaxWidth(45);
        chapterTable.getColumnModel().getColumn(1).setMaxWidth(40);
        chapterTable.getColumnModel().getColumn(2).setPreferredWidth(85);
        chapterTable.getColumnModel().getColumn(3).setPreferredWidth(85);

        selectAllBtn.addActionListener(e -> setAllChapters(true));
        selectNoneBtn.addActionListener(e -> setAllChapters(false));
        JPanel tableBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        tableBar.add(new JLabel("CHAPTERS:")); tableBar.add(selectAllBtn); tableBar.add(selectNoneBtn);

        JPanel tablePanel = new JPanel(new BorderLayout(4, 4));
        tablePanel.add(tableBar, BorderLayout.NORTH);
        tablePanel.add(new JScrollPane(chapterTable), BorderLayout.CENTER);

        // Batch queue sidebar
        queueList.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        queueList.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                super.getListCellRendererComponent(l, v, i, s, f);
                if (v instanceof File file) setText(file.getName());
                return this;
            }
        });
        queueList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && queueList.getSelectedValue() != null)
                loadFile(queueList.getSelectedValue());
        });
        clearQueueBtn.addActionListener(e -> { queueModel.clear(); splitQueueBtn.setEnabled(false); });

        JPanel queuePanel = new JPanel(new BorderLayout(4, 4));
        queuePanel.add(new JLabel(" BATCH QUEUE (Drop/Load Multi)"), BorderLayout.NORTH);
        queuePanel.add(new JScrollPane(queueList), BorderLayout.CENTER);
        queuePanel.add(clearQueueBtn, BorderLayout.SOUTH);

        // Console log area
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.BOLD, 12));

        JSplitPane topSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, queuePanel, tablePanel);
        topSplit.setDividerLocation(230);
        topSplit.setResizeWeight(0.25);

        JSplitPane centerSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topSplit, new JScrollPane(logArea));
        centerSplit.setDividerLocation(340);
        centerSplit.setResizeWeight(0.70);
        return centerSplit;
    }

    private JPanel buildBottomBar() {
        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));

        bitrateBox.setSelectedItem("192k");
        formatBox.addActionListener(e -> updateBitrateState());
        coverBtn.setEnabled(false);
        coverBtn.addActionListener(e -> extractCoverOnly());

        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        opts.add(new JLabel("FMT:"));  opts.add(formatBox);
        opts.add(new JLabel("RATE:")); opts.add(bitrateBox);
        opts.add(coverCheck);          opts.add(coverBtn);

        splitBtn.setEnabled(false);
        splitBtn.addActionListener(e -> runSplit());
        splitQueueBtn.setEnabled(false);
        splitQueueBtn.addActionListener(e -> runQueue());
        cancelBtn.setEnabled(false);
        cancelBtn.addActionListener(e -> {
            if (activeWorker != null) activeWorker.cancel(true);
            synchronized (activeProcesses) {
                activeProcesses.forEach(Process::destroyForcibly);
                activeProcesses.clear();
            }
        });

        JPanel actionBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        actionBtns.add(cancelBtn); actionBtns.add(splitQueueBtn); actionBtns.add(splitBtn);

        progressBar.setStringPainted(true);
        progressBar.setString("IDLE");

        bottom.add(opts, BorderLayout.WEST);
        bottom.add(actionBtns, BorderLayout.EAST);
        bottom.add(progressBar, BorderLayout.SOUTH);
        return bottom;
    }

    private void registerHotkeys() {
        InputMap im = getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = getRootPane().getActionMap();
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "confirmExit");
        am.put("confirmExit", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { confirmExit(); }
        });
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_I, 0), "showAbout");
        am.put("showAbout", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) {
                if (!(KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() instanceof JTextField))
                    showAboutDialog(false);
            }
        });
    }
	
	// =========================================================================
    // WINDOW MECHANICS (Drag/Snap, Borderless Edge Resize, OS Drag-and-Drop)
    // =========================================================================
    /** Enables window dragging from the top bar with 20px desktop edge snapping. */
    private void attachWindowDrag(JPanel top) {
        Point dragOffset = new Point(-1, -1);
        top.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                // Yield the outer 7px perimeter to enableBorderlessResize() to avoid drag/resize conflict
                if (e.getY() < 7 || e.getX() < 7 || e.getX() > top.getWidth() - 7) {
                    dragOffset.setLocation(-1, -1);
                    return;
                }
                dragOffset.setLocation(e.getPoint());
            }
        });
        top.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseDragged(MouseEvent e) {
                if (dragOffset.x < 0) return;
                Point p = e.getLocationOnScreen();
                int nx = p.x - dragOffset.x, ny = p.y - dragOffset.y;
                Rectangle scr = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
                int snap = 20;
                if (Math.abs(nx - scr.x) < snap) nx = scr.x;
                else if (Math.abs((nx + getWidth()) - (scr.x + scr.width)) < snap) nx = scr.x + scr.width - getWidth();
                if (Math.abs(ny - scr.y) < snap) ny = scr.y;
                else if (Math.abs((ny + getHeight()) - (scr.y + scr.height)) < snap) ny = scr.y + scr.height - getHeight();
                setLocation(nx, ny);
            }
        });
    }

    /** Intercepts mouse events within 7px of any frame edge to support undecorated resizing. */
    private void enableBorderlessResize() {
        final int edge = 7;
        final int[] dir = {0}; // Bitmask: 1=N, 2=S, 4=W, 8=E
        final Point startPt = new Point();
        final Rectangle startBounds = new Rectangle();

        Toolkit.getDefaultToolkit().addAWTEventListener(ev -> {
            if (!(ev instanceof MouseEvent me) || !isVisible()) return;
            Component c = me.getComponent();
            if (c == null || SwingUtilities.getWindowAncestor(c) != this) return;
            Point p = SwingUtilities.convertPoint(c, me.getPoint(), this);

            if (me.getID() == MouseEvent.MOUSE_MOVED) {
                int d = 0;
                if (p.y < edge) d |= 1; else if (p.y > getHeight() - edge) d |= 2;
                if (p.x < edge) d |= 4; else if (p.x > getWidth() - edge) d |= 8;
                int cur = switch (d) {
                    case 1 -> Cursor.N_RESIZE_CURSOR;  case 2 -> Cursor.S_RESIZE_CURSOR;
                    case 4 -> Cursor.W_RESIZE_CURSOR;  case 8 -> Cursor.E_RESIZE_CURSOR;
                    case 5 -> Cursor.NW_RESIZE_CURSOR; case 9 -> Cursor.NE_RESIZE_CURSOR;
                    case 6 -> Cursor.SW_RESIZE_CURSOR; case 10 -> Cursor.SE_RESIZE_CURSOR;
                    default -> Cursor.DEFAULT_CURSOR;
                };
                getRootPane().setCursor(Cursor.getPredefinedCursor(cur));
            } else if (me.getID() == MouseEvent.MOUSE_PRESSED) {
                int d = 0;
                if (p.y < edge) d |= 1; else if (p.y > getHeight() - edge) d |= 2;
                if (p.x < edge) d |= 4; else if (p.x > getWidth() - edge) d |= 8;
                dir[0] = d;
                if (d != 0) {
                    startPt.setLocation(me.getLocationOnScreen());
                    startBounds.setBounds(getBounds());
                    me.consume();
                }
            } else if (me.getID() == MouseEvent.MOUSE_DRAGGED && dir[0] != 0) {
                Point cur = me.getLocationOnScreen();
                int dx = cur.x - startPt.x, dy = cur.y - startPt.y;
                Rectangle b = new Rectangle(startBounds);
                Dimension min = getMinimumSize();
                if ((dir[0] & 8) != 0) b.width = Math.max(min.width, startBounds.width + dx);
                if ((dir[0] & 2) != 0) b.height = Math.max(min.height, startBounds.height + dy);
                if ((dir[0] & 4) != 0) {
                    int nw = Math.max(min.width, startBounds.width - dx);
                    b.x = startBounds.x + (startBounds.width - nw); b.width = nw;
                }
                if ((dir[0] & 1) != 0) {
                    int nh = Math.max(min.height, startBounds.height - dy);
                    b.y = startBounds.y + (startBounds.height - nh); b.height = nh;
                }
                setBounds(b);
                me.consume();
            } else if (me.getID() == MouseEvent.MOUSE_RELEASED) {
                dir[0] = 0;
            }
        }, AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    /** Registers OS file drag-and-drop onto the entire window to populate the batch queue. */
    private void enableDragDrop() {
        new DropTarget(this, new DropTargetAdapter() {
            @SuppressWarnings("unchecked")
            public void drop(DropTargetDropEvent e) {
                try {
                    e.acceptDrop(DnDConstants.ACTION_COPY);
                    List<File> files = (List<File>) e.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    if (!files.isEmpty()) enqueueFiles(files);
                } catch (Exception ignored) {}
            }
        });
    }

    // =========================================================================
    // THEME ENGINE
    // =========================================================================
    private void applyTheme() {
        Color bg      = darkMode ? new Color(24, 28, 36)    : new Color(212, 218, 226);
        Color panelBg = darkMode ? new Color(34, 40, 52)    : new Color(230, 235, 242);
        Color lcdBg   = darkMode ? new Color(10, 14, 10)    : new Color(245, 248, 245);
        Color lcdFg   = darkMode ? new Color(0, 255, 102)   : new Color(0, 110, 40);
        Color btnBg   = darkMode ? new Color(52, 62, 82)    : new Color(190, 200, 215);
        Color fg      = darkMode ? new Color(190, 225, 255) : new Color(20, 28, 40);
        Color border  = darkMode ? new Color(0, 180, 216)   : new Color(90, 110, 140);
        Color tableBg = darkMode ? new Color(28, 34, 44)    : Color.WHITE;
        Color tableFg = darkMode ? new Color(235, 240, 248) : new Color(20, 24, 30);

        themeBtn.setText(darkMode ? "LIGHT MODE" : "DARK MODE");
        getContentPane().setBackground(bg);
        getRootPane().setBorder(BorderFactory.createLineBorder(border, 2));
        styleTree(getContentPane(), panelBg, btnBg, fg, border);

        for (JTextComponent tc : new JTextComponent[]{logArea, fileField, outDirField}) {
            tc.setBackground(lcdBg); tc.setForeground(lcdFg); tc.setCaretColor(lcdFg);
        }
        chapterTable.setBackground(tableBg); chapterTable.setForeground(tableFg);
        chapterTable.setGridColor(border);
        chapterTable.setSelectionBackground(btnBg); chapterTable.setSelectionForeground(fg);
        chapterTable.getTableHeader().setBackground(btnBg); chapterTable.getTableHeader().setForeground(fg);

        queueList.setBackground(tableBg); queueList.setForeground(tableFg);
        queueList.setSelectionBackground(btnBg); queueList.setSelectionForeground(fg);

        progressBar.setBackground(lcdBg); progressBar.setForeground(lcdFg);
        progressBar.setBorder(BorderFactory.createLineBorder(border, 1));
        repaint();
    }

    /** Recursively applies theme colors and borders to Swing containers and controls. */
    private void styleTree(Container c, Color pBg, Color bBg, Color fg, Color bdr) {
        for (Component comp : c.getComponents()) {
            if (comp instanceof JPanel p) { p.setBackground(pBg); styleTree(p, pBg, bBg, fg, bdr); }
            else if (comp instanceof JButton b) {
                b.setBackground(bBg); b.setForeground(fg); b.setFocusPainted(false);
                b.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(bdr, 1), BorderFactory.createEmptyBorder(4, 10, 4, 10)));
            } else if (comp instanceof JLabel || comp instanceof JCheckBox) {
                comp.setForeground(fg); comp.setBackground(pBg);
            } else if (comp instanceof JComboBox<?> cb) {
                cb.setBackground(bBg); cb.setForeground(fg);
            } else if (comp instanceof JSplitPane jsp) {
                jsp.setBackground(pBg); jsp.setBorder(null); styleTree(jsp, pBg, bBg, fg, bdr);
            } else if (comp instanceof JScrollPane sp) {
                sp.setBorder(BorderFactory.createLineBorder(bdr, 2)); sp.getViewport().setBackground(pBg);
            }
        }
    }
	
	// =========================================================================
    // CONFIG & LIFECYCLE (Settings .ini, Dependency Check, About Dialog, Exit)
    // =========================================================================
    private void confirmExit() {
        int res = JOptionPane.showConfirmDialog(
            this, "Exit Chapter Splitter?", "Confirm Exit", JOptionPane.YES_NO_OPTION
        );
        if (res == JOptionPane.YES_OPTION) {
            saveConfig();
            System.exit(0);
        }
    }

    /** Verifies ffmpeg and ffprobe are reachable on PATH in the background at startup. */
    private void checkDependencies() {
        new Thread(() -> {
            List<String> missing = new ArrayList<>();
            for (String tool : new String[]{"ffmpeg", "ffprobe"}) {
                try {
                    Process p = new ProcessBuilder(tool, "-version")
                        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    if (p.waitFor() != 0) missing.add(tool);
                } catch (Exception e) { missing.add(tool); }
            }
            if (!missing.isEmpty()) {
                String msg = "Missing required tool(s) on PATH: " + String.join(", ", missing)
                    + "\nInstall FFmpeg (e.g., winget install Gyan.FFmpeg) and restart.";
                SwingUtilities.invokeLater(() -> {
                    logArea.append("[WARNING] " + msg + "\n");
                    JOptionPane.showMessageDialog(this, msg, "Missing Dependency", JOptionPane.WARNING_MESSAGE);
                });
            }
        }).start();
    }

    /** Loads theme, format, bitrate, cover toggle, and window bounds from ChapterSplitter.ini. */
    private boolean loadConfig() {
        Path ini = Paths.get("ChapterSplitter.ini");
        if (!Files.exists(ini)) return false;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(ini)) {
            p.load(in);
            darkMode = Boolean.parseBoolean(p.getProperty("darkMode", "true"));
            int fmt = Integer.parseInt(p.getProperty("formatIndex", "0"));
            if (fmt >= 0 && fmt < formatBox.getItemCount()) formatBox.setSelectedIndex(fmt);
            bitrateBox.setSelectedItem(p.getProperty("bitrate", "192k"));
            coverCheck.setSelected(Boolean.parseBoolean(p.getProperty("extractCover", "true")));
            if (p.containsKey("winX") && p.containsKey("winY")) {
                int x = Integer.parseInt(p.getProperty("winX"));
                int y = Integer.parseInt(p.getProperty("winY"));
                int w = Math.max(640, Integer.parseInt(p.getProperty("winW", "800")));
                int h = Math.max(480, Integer.parseInt(p.getProperty("winH", "600")));
                setBounds(x, y, w, h);
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Persists current user preferences and window geometry to ChapterSplitter.ini. */
    private void saveConfig() {
        Properties p = new Properties();
        p.setProperty("darkMode", String.valueOf(darkMode));
        p.setProperty("formatIndex", String.valueOf(formatBox.getSelectedIndex()));
        p.setProperty("bitrate", String.valueOf(bitrateBox.getSelectedItem()));
        p.setProperty("extractCover", String.valueOf(coverCheck.isSelected()));
        Rectangle b = getBounds();
        p.setProperty("winX", String.valueOf(b.x));
        p.setProperty("winY", String.valueOf(b.y));
        p.setProperty("winW", String.valueOf(b.width));
        p.setProperty("winH", String.valueOf(b.height));
        try (OutputStream out = Files.newOutputStream(Paths.get("ChapterSplitter.ini"))) {
            p.store(out, "ChapterSplitter Configuration");
        } catch (Exception ignored) {}
    }

    /** Displays a borderless modal About dialog with optional 15s auto-dismiss timer. */
    private void showAboutDialog(boolean autoClose) {
        JDialog dlg = new JDialog(this, "About ChapterSplitter", true);
        dlg.setUndecorated(true);
        Color bg    = darkMode ? new Color(20, 24, 32)  : new Color(230, 235, 242);
        Color fg    = darkMode ? Color.WHITE            : new Color(20, 28, 40);
        Color bdr   = darkMode ? new Color(0, 180, 216) : new Color(90, 110, 140);
        Color btnBg = darkMode ? new Color(52, 62, 82)  : new Color(190, 200, 215);

        JPanel panel = new JPanel(new BorderLayout(0, 12));
        panel.setBackground(bg);
        panel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(bdr, 2), BorderFactory.createEmptyBorder(16, 22, 16, 22)
        ));

        JLabel title = new JLabel("CHAPTER SPLITTER  v1.0", SwingConstants.CENTER);
        title.setFont(new Font(Font.MONOSPACED, Font.BOLD, 20));
        title.setForeground(bdr);

        String info =
            "Audiobook Chapter Splitter\n" +
            "-----------------------------------------------\n" +
            "Author:   Troy Rinier / Gemini\n" +
            "Created:  11/22/26\n" +
            "Version:  1.0\n" +
            "Runtime:  Java " + System.getProperty("java.version") + " (Swing) + FFmpeg\n" +
            "Threads:  " + Runtime.getRuntime().availableProcessors() + " CPU Cores\n\n" +
            "Controls: [I] About  |  [Esc] Exit";

        JTextArea area = new JTextArea(info);
        area.setEditable(false); area.setFocusable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 16));
        area.setBackground(bg); area.setForeground(fg);

        final javax.swing.Timer[] countdown = new javax.swing.Timer[1];
        final int[] secsLeft = {15};
        JButton btnClose = new JButton(autoClose ? "Close (15s)" : "Close");
        btnClose.setBackground(btnBg); btnClose.setForeground(fg); btnClose.setFocusPainted(false);
        btnClose.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(bdr, 1), BorderFactory.createEmptyBorder(4, 10, 4, 10)
        ));

        Runnable dismiss = () -> { if (countdown[0] != null) countdown[0].stop(); dlg.dispose(); };
        btnClose.addActionListener(e -> dismiss.run());
        MouseAdapter clickDismiss = new MouseAdapter() { @Override public void mouseClicked(MouseEvent e) { dismiss.run(); } };
        panel.addMouseListener(clickDismiss); area.addMouseListener(clickDismiss);

        for (int k : new int[]{KeyEvent.VK_ESCAPE, KeyEvent.VK_ENTER, KeyEvent.VK_SPACE, KeyEvent.VK_I}) {
            dlg.getRootPane().registerKeyboardAction(
                e -> dismiss.run(), KeyStroke.getKeyStroke(k, 0), JComponent.WHEN_IN_FOCUSED_WINDOW
            );
        }
        if (autoClose) {
            countdown[0] = new javax.swing.Timer(1000, e -> {
                if (--secsLeft[0] <= 0) dismiss.run();
                else btnClose.setText("Close (" + secsLeft[0] + "s)");
            });
            countdown[0].start();
        }

        panel.add(title, BorderLayout.NORTH); panel.add(area, BorderLayout.CENTER); panel.add(btnClose, BorderLayout.SOUTH);
        dlg.setContentPane(panel); dlg.pack(); dlg.setLocationRelativeTo(this); dlg.setVisible(true);
    }
	
	// =========================================================================
    // FILE & QUEUE MANAGEMENT
    // =========================================================================
    private void setAllChapters(boolean selected) {
        for (int r = 0; r < tableModel.getRowCount(); r++) tableModel.setValueAt(selected, r, 0);
    }

    /** Enables bitrate selection only for lossy formats that use -b:a (1=M4A/AAC, 2=MP3). */
    private void updateBitrateState() {
        int idx = formatBox.getSelectedIndex();
        bitrateBox.setEnabled(activeWorker == null && (idx == 1 || idx == 2));
    }

    /** Converts raw ffprobe seconds (e.g. "4321.5") to HH:MM:SS.mmm for display and FFmpeg seeking. */
    private String formatTime(String secStr) {
        try {
            double s = Double.parseDouble(secStr);
            int hrs = (int) (s / 3600);
            int mins = (int) ((s % 3600) / 60);
            double secs = s % 60;
            return String.format("%02d:%02d:%06.3f", hrs, mins, secs);
        } catch (Exception e) { return secStr; }
    }

    /** Adds unique files to the batch queue; ignored while an export is active to prevent state races. */
    private void enqueueFiles(List<File> files) {
        if (activeWorker != null) return;
        File firstAdded = null;
        for (File f : files) {
            if (f.isFile() && !queueModel.contains(f)) {
                queueModel.addElement(f);
                if (firstAdded == null) firstAdded = f;
            }
        }
        splitQueueBtn.setEnabled(!queueModel.isEmpty());
        if (firstAdded != null) queueList.setSelectedValue(firstAdded, true);
    }

    private void chooseFile() {
        JFileChooser fc = new JFileChooser();
        fc.setMultiSelectionEnabled(true);
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            enqueueFiles(Arrays.asList(fc.getSelectedFiles()));
        }
    }

    /** Scans the selected audiobook's chapter metadata asynchronously and populates the table. */
    private void loadFile(File f) {
        inputFile = f;
        fileField.setText(f.getAbsolutePath());
        String base = f.getName().contains(".") ? f.getName().substring(0, f.getName().lastIndexOf('.')) : f.getName();
        outDirField.setText(f.toPath().getParent().resolve(base + "_chapters").toString());
        tableModel.setRowCount(0);
        splitBtn.setEnabled(false);
        coverBtn.setEnabled(true);
        logArea.setText("[SCANNING] " + f.getName() + "...\n");

        new SwingWorker<List<String[]>, Void>() {
            @Override protected List<String[]> doInBackground() throws Exception {
                return parseChapters(f);
            }
            @Override protected void done() {
                try {
                    List<String[]> chapters = get();
                    for (int i = 0; i < chapters.size(); i++) {
                        String[] ch = chapters.get(i);
                        String title = ch[2].isEmpty() ? "Chapter " + (i + 1) : ch[2];
                        tableModel.addRow(new Object[]{true, String.valueOf(i + 1), formatTime(ch[0]), formatTime(ch[1]), title});
                    }
                    splitBtn.setEnabled(!chapters.isEmpty());
                    logArea.append("[READY] Found " + chapters.size() + " chapters.\n");
                } catch (Exception ex) {
                    logArea.append("Error: " + ex.getMessage() + "\n");
                }
            }
        }.execute();
    }

    private void chooseOutDir() {
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
            outDirField.setText(fc.getSelectedFile().getAbsolutePath());
    }
	
    // =========================================================================
    // FFMPEG EXPORT ENGINE
    // =========================================================================
    /** Locks queue, format, and action controls during active exports to prevent state races. */
    private void setExportBusy(boolean busy) {
        splitBtn.setEnabled(!busy && inputFile != null && tableModel.getRowCount() > 0);
        coverBtn.setEnabled(!busy && inputFile != null);
        splitQueueBtn.setEnabled(!busy && !queueModel.isEmpty());
        clearQueueBtn.setEnabled(!busy);
        queueList.setEnabled(!busy);
        cancelBtn.setEnabled(busy);
        formatBox.setEnabled(!busy);
        if (busy) bitrateBox.setEnabled(false); else updateBitrateState();
    }

    /** Extracts embedded album artwork as cover.jpg without splitting chapters. */
    private void extractCoverOnly() {
        if (inputFile == null || activeWorker != null) return;
        Path outDir = Paths.get(outDirField.getText().trim());
        coverBtn.setEnabled(false);
        new SwingWorker<Boolean, Void>() {
            @Override protected Boolean doInBackground() throws Exception {
                Files.createDirectories(outDir);
                Path out = outDir.resolve("cover.jpg");
                Process cp = new ProcessBuilder("ffmpeg", "-y", "-i", inputFile.getAbsolutePath(),
                    "-an", "-vcodec", "mjpeg", "-frames:v", "1", out.toString()
                ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                return cp.waitFor() == 0 && Files.exists(out);
            }
            @Override protected void done() {
                try {
                    logArea.append(get() ? "[COVER] Saved cover.jpg -> " + outDir + "\n"
                                         : "[COVER] No embedded cover found.\n");
                } catch (Exception ex) { logArea.append("[COVER] Error: " + ex.getMessage() + "\n"); }
                coverBtn.setEnabled(activeWorker == null && inputFile != null);
            }
        }.execute();
    }

    /**
     * Parallel chapter exporter shared by runSplit() and runQueue().
     * Places -ss/-to BEFORE -i for fast input seeking (avoids decoding prior audio).
     */
    private void exportChapters(File src, Path outDir, List<String[]> chapters, int fmtIdx,
                                String br, String prefix, BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        String name = src.getName();
        int dot = name.lastIndexOf('.');
        String origExt = dot > 0 ? name.substring(dot) : ".m4a";
        String ext = switch (fmtIdx) {
            case 1 -> ".m4a"; case 2 -> ".mp3"; case 3 -> ".flac";
            case 4 -> ".ogg"; case 5 -> ".wav"; default -> origExt;
        };
        Files.createDirectories(outDir);
        if (coverCheck.isSelected()) {
            log.accept("Extracting cover.jpg...");
            Process cp = new ProcessBuilder("ffmpeg", "-y", "-i", src.getAbsolutePath(),
                "-an", "-vcodec", "mjpeg", "-frames:v", "1", outDir.resolve("cover.jpg").toString()
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            cp.waitFor();
        }
        SwingUtilities.invokeLater(() -> {
            progressBar.setMaximum(chapters.size());
            progressBar.setValue(0);
            progressBar.setString(prefix + "0 / " + chapters.size());
        });

        int threads = Math.max(1, Runtime.getRuntime().availableProcessors());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger completed = new AtomicInteger(0);
        for (int i = 0; i < chapters.size(); i++) {
            final int idx = i;
            final String[] ch = chapters.get(i);
            pool.submit(() -> {
                if (cancelled.getAsBoolean()) return;
                try {
                    String title = ch[2].isEmpty() ? "Chapter " + (idx + 1) : ch[2];
                    String safeTitle = title.replaceAll("[^a-zA-Z0-9._ -]", "_").trim();
                    if (safeTitle.isEmpty()) safeTitle = "Chapter_" + (idx + 1);
                    String outName = String.format("%02d - %s%s", idx + 1, safeTitle, ext);
                    log.accept("Exporting: " + outName);
                    List<String> cmd = new ArrayList<>(List.of(
                        "ffmpeg", "-y", "-ss", ch[0], "-to", ch[1],
                        "-i", src.getAbsolutePath(), "-map_chapters", "-1",
                        "-metadata", "title=" + title,
                        "-metadata", "track=" + (idx + 1) + "/" + chapters.size()
                    ));
                    switch (fmtIdx) {
                        case 1 -> cmd.addAll(List.of("-vn", "-c:a", "aac", "-b:a", br));
                        case 2 -> cmd.addAll(List.of("-vn", "-c:a", "libmp3lame", "-b:a", br));
                        case 3 -> cmd.addAll(List.of("-vn", "-c:a", "flac"));
                        case 4 -> cmd.addAll(List.of("-vn", "-c:a", "libvorbis", "-q:a", "5"));
                        case 5 -> cmd.addAll(List.of("-vn", "-c:a", "pcm_s16le"));
                        default -> cmd.addAll(List.of("-c", "copy"));
                    }
                    cmd.add(outDir.resolve(outName).toAbsolutePath().toString());
                    Process p = new ProcessBuilder(cmd)
                        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    activeProcesses.add(p);
                    try { p.waitFor(); } finally { activeProcesses.remove(p); }
                    int doneCount = completed.incrementAndGet();
                    SwingUtilities.invokeLater(() -> {
                        progressBar.setValue(doneCount);
                        progressBar.setString(prefix + doneCount + " / " + chapters.size());
                    });
                } catch (Exception ex) {
                    if (!cancelled.getAsBoolean()) log.accept("Error on ch " + (idx + 1) + ": " + ex.getMessage());
                }
            });
        }
        pool.shutdown();
        while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) {
            if (cancelled.getAsBoolean()) { pool.shutdownNow(); return; }
        }
    }

    /** Exports only the checked chapters from the currently loaded file. */
    private void runSplit() {
        if (chapterTable.isEditing()) chapterTable.getCellEditor().stopCellEditing();
        List<String[]> chapters = new ArrayList<>();
        for (int r = 0; r < tableModel.getRowCount(); r++) {
            if (Boolean.TRUE.equals(tableModel.getValueAt(r, 0))) {
                chapters.add(new String[]{
                    String.valueOf(tableModel.getValueAt(r, 2)),
                    String.valueOf(tableModel.getValueAt(r, 3)),
                    String.valueOf(tableModel.getValueAt(r, 4))
                });
            }
        }
        if (chapters.isEmpty()) { logArea.append("No chapters selected.\n"); return; }
        setExportBusy(true);
        logArea.setText("");
        int fmtIdx = formatBox.getSelectedIndex();
        String br = (String) bitrateBox.getSelectedItem();
        Path outDir = Paths.get(outDirField.getText().trim());

        activeWorker = new SwingWorker<Void, String>() {
            @Override protected Void doInBackground() throws Exception {
                publish("Exporting " + chapters.size() + " chapters -> " + outDir);
                exportChapters(inputFile, outDir, chapters, fmtIdx, br, "", this::isCancelled, this::publish);
                publish("Done.");
                return null;
            }
            @Override protected void process(List<String> chunks) { chunks.forEach(l -> logArea.append(l + "\n")); }
            @Override protected void done() {
                if (isCancelled()) { progressBar.setString("CANCELLED"); logArea.append("Operation cancelled.\n"); }
                else { try { get(); progressBar.setString("DONE"); } catch (Exception ex) { logArea.append("Error: " + ex.getMessage() + "\n"); } }
                activeProcesses.clear(); activeWorker = null; setExportBusy(false);
            }
        };
        activeWorker.execute();
    }

    /** Sequentially processes every file in the batch queue into its own *_chapters folder. */
    private void runQueue() {
        if (queueModel.isEmpty()) return;
        List<File> files = Collections.list(queueModel.elements());
        setExportBusy(true);
        logArea.setText("");
        int fmtIdx = formatBox.getSelectedIndex();
        String br = (String) bitrateBox.getSelectedItem();

        activeWorker = new SwingWorker<Void, String>() {
            @Override protected Void doInBackground() throws Exception {
                for (int i = 0; i < files.size(); i++) {
                    if (isCancelled()) return null;
                    File f = files.get(i);
                    publish("=== [" + (i + 1) + "/" + files.size() + "] " + f.getName() + " ===");
                    List<String[]> chapters = parseChapters(f);
                    if (chapters.isEmpty()) { publish("No chapters found, skipping."); continue; }
                    String base = f.getName().contains(".") ? f.getName().substring(0, f.getName().lastIndexOf('.')) : f.getName();
                    Path outDir = f.toPath().getParent().resolve(base + "_chapters");
                    exportChapters(f, outDir, chapters, fmtIdx, br, "File " + (i + 1) + "/" + files.size() + " ", this::isCancelled, this::publish);
                }
                publish("Batch queue complete.");
                return null;
            }
            @Override protected void process(List<String> chunks) { chunks.forEach(l -> logArea.append(l + "\n")); }
            @Override protected void done() {
                if (isCancelled()) { progressBar.setString("CANCELLED"); logArea.append("Queue cancelled.\n"); }
                else { try { get(); progressBar.setString("QUEUE DONE"); } catch (Exception ex) { logArea.append("Error: " + ex.getMessage() + "\n"); } }
                activeProcesses.clear(); activeWorker = null; setExportBusy(false);
            }
        };
        activeWorker.execute();
    }

    /** Queries ffprobe for chapter start_time, end_time, and title tags in flat format. */
    private List<String[]> parseChapters(File file) throws Exception {
        Process p = new ProcessBuilder(
            "ffprobe", "-i", file.getAbsolutePath(),
            "-print_format", "flat", "-show_chapters", "-loglevel", "error"
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String output = new String(p.getInputStream().readAllBytes());
        p.waitFor();

        Map<Integer, String[]> map = new TreeMap<>();
        Pattern pat = Pattern.compile("chapters\\.chapter\\.(\\d+)\\.(start_time|end_time|tags\\.title)=\"([^\"]*)\"");
        Matcher m = pat.matcher(output);
        while (m.find()) {
            String[] entry = map.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new String[]{"0", "0", ""});
            switch (m.group(2)) {
                case "start_time" -> entry[0] = m.group(3);
                case "end_time"   -> entry[1] = m.group(3);
                case "tags.title" -> entry[2] = m.group(3);
            }
        }
        return new ArrayList<>(map.values());
    }

    // =========================================================================
    // ENTRY POINT
    // =========================================================================
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ChapterSplitter().setVisible(true));
    }
}