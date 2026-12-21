package kvm;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import java.awt.Font;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {

        }
        installFonts();

        SwingUtilities.invokeLater(() -> {
            ModeController controller = new ModeController();
            Ui ui = new Ui(controller);
            ui.show();

            Runtime.getRuntime().addShutdownHook(
                    new Thread(controller::shutdown, "shutdown-hook"));

            Thread init = new Thread(() -> {
                controller.start();
                SwingUtilities.invokeLater(() -> {
                    Timer t = new Timer(400, e -> {
                        ((Timer) e.getSource()).stop();
                        ui.autoConnect();
                    });
                    t.setRepeats(false);
                    t.start();
                });
            }, "app-init");
            init.setDaemon(true);
            init.start();
        });
    }

    private static void installFonts() {
        Font label = new Font("Segoe UI", Font.PLAIN, 12);
        String[] keys = {
                "Label.font", "Button.font", "CheckBox.font", "RadioButton.font",
                "ComboBox.font", "TextArea.font", "TextField.font", "TitledBorder.font",
                "OptionPane.messageFont", "OptionPane.buttonFont", "ToolTip.font",
        };
        for (String key : keys) {
            UIManager.put(key, label);
        }
    }
}
