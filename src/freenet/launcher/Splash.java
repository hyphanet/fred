package freenet.launcher;

import java.awt.BorderLayout;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JProgressBar;
import javax.swing.JWindow;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/** The small "Starting Hyphanet" window of the menu entry. Does nothing without a screen. */
final class Splash {
	private final JWindow window;

	private Splash(JWindow window) {
		this.window = window;
	}

	static List<Image> icons() {
		List<Image> out = new ArrayList<Image>();
		for (int size : new int[] { 16, 32, 48, 64, 128, 256 }) {
			try {
				java.net.URL url = Splash.class.getResource("icons/hyphanet-" + size + ".png");
				if (url != null)
					out.add(ImageIO.read(url));
			} catch (Exception e) {
				// no icon
			}
		}
		return out;
	}

	static Splash show(final Home home) {
		if (GraphicsEnvironment.isHeadless())
			return null;
		try {
			final JWindow[] holder = new JWindow[1];
			SwingUtilities.invokeAndWait(new Runnable() {
				@Override
				public void run() {
					JWindow w = new JWindow();
					List<Image> icons = icons();
					w.setIconImages(icons);
					JLabel label = new JLabel("Starting Hyphanet...", SwingConstants.CENTER);
					label.setBorder(BorderFactory.createEmptyBorder(16, 24, 8, 24));
					if (icons.size() >= 5)
						label.setIcon(new ImageIcon(icons.get(4)));
					label.setHorizontalTextPosition(SwingConstants.CENTER);
					label.setVerticalTextPosition(SwingConstants.BOTTOM);
					JProgressBar bar = new JProgressBar();
					bar.setIndeterminate(true);
					bar.setBorder(BorderFactory.createEmptyBorder(0, 24, 16, 24));
					w.getContentPane().add(label, BorderLayout.CENTER);
					w.getContentPane().add(bar, BorderLayout.SOUTH);
					w.pack();
					w.setLocationRelativeTo(null);
					w.setVisible(true);
					holder[0] = w;
				}
			});
			return new Splash(holder[0]);
		} catch (Exception | LinkageError e) {
			return null;
		}
	}

	static void close(final Splash s) {
		if (s == null)
			return;
		SwingUtilities.invokeLater(new Runnable() {
			@Override
			public void run() {
				s.window.dispose();
			}
		});
	}

	static void error(Splash s, String message) {
		close(s);
		System.out.println(message);
		if (GraphicsEnvironment.isHeadless())
			return;
		try {
			JOptionPane.showMessageDialog(null, message, "Hyphanet", JOptionPane.ERROR_MESSAGE);
		} catch (Exception | LinkageError e) {
			// no screen
		}
	}
}
