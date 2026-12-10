package org.example.flyscrapper.ui;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.example.flyscrapper.excel.ExcelWriter;
import org.example.flyscrapper.model.DateRange;
import org.example.flyscrapper.model.SiteResult;
import org.example.flyscrapper.scrape.FlightSite;
import org.example.flyscrapper.scrape.EdreamsSite;
import org.example.flyscrapper.scrape.IberiaSite;
import org.example.flyscrapper.scrape.KayakSite;
import org.example.flyscrapper.scrape.QatarSite;
import org.example.flyscrapper.scrape.SearchRunner;
import org.example.flyscrapper.scrape.SkyscannerSite;
import org.example.flyscrapper.scrape.UserGate;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.Collectors;

public class MainWindow extends JFrame {

    /** Japan's international gateways (Tokyo Narita & Haneda, Osaka Kansai). Editable in the window. */
    private static final String DEFAULT_AIRPORTS = "NRT, HND, KIX";

    private final JComboBox<String> monthBox = new JComboBox<>();
    private final JSpinner yearSpinner;
    private final JSpinner intervalSpinner = new JSpinner(new SpinnerNumberModel(14, 1, 30, 1));
    private final JTextField airportsField = new JTextField(DEFAULT_AIRPORTS, 18);
    private final Map<FlightSite, JCheckBox> siteBoxes = new LinkedHashMap<>();
    private final Map<FlightSite, JCheckBox> askBoxes = new LinkedHashMap<>();
    private final JButton readButton = new JButton("Read page");
    private final JButton skipButton = new JButton("Skip");
    private final JLabel promptLabel = new JLabel(" ");
    private final BlockingQueue<UserGate.Choice> choices = new LinkedBlockingQueue<>();
    private final JLabel combosLabel = new JLabel();
    private final JButton generateButton = new JButton("Generate excel");
    private final JButton stopButton = new JButton("Stop");
    private final JProgressBar progressBar = new JProgressBar();
    private final JTextArea logArea = new JTextArea(16, 70);

    private volatile boolean stopRequested;

    public MainWindow() {
        super("FlyScrapper · Madrid (MAD) → Japan");
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        LocalDate next = LocalDate.now().plusMonths(1);
        for (Month m : Month.values()) monthBox.addItem(m.getDisplayName(TextStyle.FULL, Locale.ENGLISH));
        monthBox.setSelectedIndex(next.getMonthValue() - 1);
        yearSpinner = new JSpinner(new SpinnerNumberModel(next.getYear(), LocalDate.now().getYear(), 2100, 1));
        yearSpinner.setEditor(new JSpinner.NumberEditor(yearSpinner, "#"));

        for (FlightSite s : List.of(new SkyscannerSite(), new KayakSite(), new EdreamsSite(), new QatarSite(), new IberiaSite())) {
            // Iberia's search link currently answers "not found": off by default
            siteBoxes.put(s, new JCheckBox(s.name(), !(s instanceof IberiaSite)));
            // Skyscanner checks hardest for bots: by default you confirm each of its pages yourself
            askBoxes.put(s, new JCheckBox(s.name(), s instanceof SkyscannerSite));
        }

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 6, 4, 6);
        g.anchor = GridBagConstraints.WEST;
        int y = 0;
        addRow(form, g, y++, "Origin:", new JLabel("Madrid – Adolfo Suárez Madrid-Barajas (MAD)"));
        addRow(form, g, y++, "Month:", monthBox);
        addRow(form, g, y++, "Year:", yearSpinner);
        addRow(form, g, y++, "Interval (days):", intervalSpinner);
        addRow(form, g, y++, "Japan airports:", airportsField);
        JPanel sitesPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        siteBoxes.values().forEach(cb -> {
            sitesPanel.add(cb);
            sitesPanel.add(Box.createHorizontalStrut(10));
        });
        addRow(form, g, y++, "Websites:", sitesPanel);
        JPanel askPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        askBoxes.values().forEach(cb -> {
            askPanel.add(cb);
            askPanel.add(Box.createHorizontalStrut(10));
        });
        askPanel.setToolTipText("For these sites you press 'Read page' until one page loads without a human check; then they are read automatically");
        addRow(form, g, y++, "Confirm first page:", askPanel);
        addRow(form, g, y++, "", combosLabel);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        generateButton.setFont(generateButton.getFont().deriveFont(Font.BOLD));
        stopButton.setEnabled(false);
        buttons.add(generateButton);
        buttons.add(stopButton);
        buttons.add(Box.createHorizontalStrut(30));
        readButton.setEnabled(false);
        skipButton.setEnabled(false);
        buttons.add(readButton);
        buttons.add(skipButton);
        addRow(form, g, y, "", buttons);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        progressBar.setStringPainted(true);

        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        promptLabel.setFont(promptLabel.getFont().deriveFont(Font.BOLD));
        promptLabel.setForeground(new Color(0xB3, 0x5C, 0x00));
        JPanel top = new JPanel(new BorderLayout(4, 4));
        top.add(promptLabel, BorderLayout.NORTH);
        top.add(progressBar, BorderLayout.SOUTH);
        bottom.add(top, BorderLayout.NORTH);
        bottom.add(new JScrollPane(logArea), BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        root.add(form, BorderLayout.NORTH);
        root.add(bottom, BorderLayout.CENTER);
        setContentPane(root);

        Runnable refresh = this::updateCombos;
        monthBox.addActionListener(e -> refresh.run());
        yearSpinner.addChangeListener(e -> refresh.run());
        intervalSpinner.addChangeListener(e -> refresh.run());
        airportsField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refresh.run(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refresh.run(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refresh.run(); }
        });
        siteBoxes.values().forEach(cb -> cb.addActionListener(e -> refresh.run()));
        updateCombos();

        generateButton.addActionListener(e -> generate());
        stopButton.addActionListener(e -> {
            stopRequested = true;
            stopButton.setEnabled(false);
            log("Stopping after the current search…");
            choices.offer(UserGate.Choice.SKIP);
        });
        readButton.addActionListener(e -> choices.offer(UserGate.Choice.READ));
        skipButton.addActionListener(e -> choices.offer(UserGate.Choice.SKIP));

        pack();
        setLocationRelativeTo(null);
    }

    private static void addRow(JPanel p, GridBagConstraints g, int y, String label, JComponent comp) {
        g.gridy = y;
        g.gridx = 0;
        p.add(new JLabel(label), g);
        g.gridx = 1;
        p.add(comp, g);
    }

    private YearMonth selectedMonth() {
        return YearMonth.of((Integer) yearSpinner.getValue(), monthBox.getSelectedIndex() + 1);
    }

    private int interval() {
        return (Integer) intervalSpinner.getValue();
    }

    private List<String> airports() {
        return Arrays.stream(airportsField.getText().split("[,;\\s]+"))
                .map(String::trim).map(String::toUpperCase).filter(s -> s.matches("[A-Z]{3,4}")).distinct().toList();
    }

    private List<FlightSite> selectedSites() {
        List<FlightSite> out = new ArrayList<>();
        siteBoxes.forEach((s, cb) -> {
            if (cb.isSelected()) out.add(s);
        });
        return out;
    }

    private void updateCombos() {
        int combos = DateRange.forMonth(selectedMonth(), interval()).size();
        int searches = combos * airports().size() * selectedSites().size();
        combosLabel.setText(combos + " date combinations · " + searches + " searches (≈ "
                + Math.max(1, searches * 35 / 60) + " min)");
    }

    private void generate() {
        YearMonth month = selectedMonth();
        int interval = interval();
        List<DateRange> ranges = DateRange.forMonth(month, interval);
        List<FlightSite> sites = selectedSites();
        List<String> airports = airports();

        if (ranges.isEmpty()) {
            error("An interval of " + interval + " days does not fit inside " + month + ".");
            return;
        }
        if (sites.isEmpty()) {
            error("Select at least one website.");
            return;
        }
        if (airports.isEmpty()) {
            error("Enter at least one Japanese airport code (e.g. NRT, HND, KIX).");
            return;
        }
        if (ranges.getLast().to().isBefore(LocalDate.now())) {
            error(month + " is in the past.");
            return;
        }

        stopRequested = false;
        setRunning(true);
        logArea.setText("");
        log("Searching " + ranges.size() + " date combinations in " + month + " (interval " + interval
                + " days), MAD → " + String.join("/", airports));
        log("A normal Chrome window will open. When a site asks you to prove you are human, solve it there"
                + " and press Read page here.");

        List<String> siteNames = sites.stream().map(FlightSite::name).toList();
        Set<String> askSites = askBoxes.entrySet().stream().filter(en -> en.getValue().isSelected())
                .map(en -> en.getKey().name()).collect(Collectors.toSet());
        choices.clear();
        UserGate gate = new UserGate() {
            @Override
            public void show(String message) {
                choices.clear();
                if (stopRequested) choices.offer(Choice.SKIP);
                SwingUtilities.invokeLater(() -> {
                    promptLabel.setText("▶ " + message);
                    readButton.setEnabled(true);
                    skipButton.setEnabled(true);
                });
            }

            @Override
            public Choice poll() {
                return choices.poll();
            }

            @Override
            public Choice await(String message) throws InterruptedException {
                show(message);
                SwingUtilities.invokeLater(() -> {
                    promptLabel.setForeground(new Color(0xC0, 0x1E, 0x1E));
                    Toolkit.getDefaultToolkit().beep();
                    toFront();
                });
                try {
                    return choices.take();
                } finally {
                    SwingUtilities.invokeLater(() -> promptLabel.setForeground(new Color(0xB3, 0x5C, 0x00)));
                }
            }

            @Override
            public void hide() {
                SwingUtilities.invokeLater(() -> {
                    promptLabel.setText(" ");
                    readButton.setEnabled(false);
                    skipButton.setEnabled(false);
                });
            }
        };
        SwingWorker<Map<DateRange, Map<String, SiteResult>>, String> worker = new SwingWorker<>() {
            @Override
            protected Map<DateRange, Map<String, SiteResult>> doInBackground() throws Exception {
                SearchRunner runner = new SearchRunner(sites, airports, this::publish,
                        (done, total) -> SwingUtilities.invokeLater(() -> {
                            progressBar.setMaximum(total);
                            progressBar.setValue(done);
                            progressBar.setString(done + " / " + total);
                        }),
                        () -> stopRequested, gate, askSites);
                return runner.run(ranges);
            }

            @Override
            protected void process(List<String> lines) {
                lines.forEach(MainWindow.this::log);
            }

            @Override
            protected void done() {
                setRunning(false);
                try {
                    Map<DateRange, Map<String, SiteResult>> results = get();
                    log("Search finished. Building the Excel file…");
                    XSSFWorkbook wb = ExcelWriter.build(results, siteNames);
                    XSSFWorkbook raw = ExcelWriter.buildRaw(results);
                    save(wb, raw, "Japan_flights_" + month + "_" + interval + "days.xlsx");
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    log("FAILED: " + cause);
                    error("The search failed:\n" + cause.getMessage());
                }
            }
        };
        worker.execute();
    }

    /** Asks where to save; asks again if the user cancels by mistake. */
    private void save(XSSFWorkbook wb, XSSFWorkbook raw, String defaultName) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save Excel file");
        chooser.setFileFilter(new FileNameExtensionFilter("Excel workbook (*.xlsx)", "xlsx"));
        chooser.setSelectedFile(new File(System.getProperty("user.home"), defaultName));
        while (true) {
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
                int discard = JOptionPane.showConfirmDialog(this, "Discard the results without saving?",
                        "Not saved", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                if (discard == JOptionPane.YES_OPTION) {
                    log("Results discarded.");
                    try { wb.close(); raw.close(); } catch (Exception ignored) { }
                    return;
                }
                continue;
            }
            File f = chooser.getSelectedFile();
            if (!f.getName().toLowerCase(Locale.ROOT).endsWith(".xlsx")) f = new File(f.getPath() + ".xlsx");
            if (f.exists() && JOptionPane.showConfirmDialog(this, f.getName() + " exists. Replace it?",
                    "Replace file", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                continue;
            }
            File rawFile = new File(f.getPath().replaceFirst("(?i)\\.xlsx$", "") + "_raw.xlsx");
            try (OutputStream out = new FileOutputStream(f); OutputStream rawOut = new FileOutputStream(rawFile)) {
                ExcelWriter.write(wb, out);
                ExcelWriter.write(raw, rawOut);
                wb.close();
                raw.close();
                log("Saved " + f.getAbsolutePath());
                log("Saved " + rawFile.getAbsolutePath() + " (every offer read, with the page text)");
                JOptionPane.showMessageDialog(this, "Excel saved:\n" + f.getAbsolutePath()
                        + "\n\nAll the raw data:\n" + rawFile.getAbsolutePath());
                return;
            } catch (Exception ex) {
                error("Could not save the file:\n" + ex.getMessage());
            }
        }
    }

    private void setRunning(boolean running) {
        generateButton.setEnabled(!running);
        stopButton.setEnabled(running);
        monthBox.setEnabled(!running);
        yearSpinner.setEnabled(!running);
        intervalSpinner.setEnabled(!running);
        airportsField.setEnabled(!running);
        siteBoxes.values().forEach(cb -> cb.setEnabled(!running));
        askBoxes.values().forEach(cb -> cb.setEnabled(!running));
    }

    private void log(String line) {
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private void error(String msg) {
        JOptionPane.showMessageDialog(this, msg, "FlyScrapper", JOptionPane.ERROR_MESSAGE);
    }
}
