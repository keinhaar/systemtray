package de.exware.systemtray;
import java.awt.AWTException;
import java.awt.SystemTray;
import java.util.ArrayList;
import java.util.List;

/**
 * Replacement for Javas SystemTray class, which does not work on
 * modern Linux Desktops.
 * This Version works on Linux, Windows and MacOS
 * The API should be identical to the Javas SystemTray, so you could simply replace it.
 */
public class NativeSystemTray
{

    private static NativeSystemTray instance;
    private static Boolean useLinuxNative = null;
    private final List<NativeTrayIcon> icons = new ArrayList<>();

    private NativeSystemTray()
    {
    }

    public static synchronized boolean isSupported()
    {
        if (isLinuxNativeAvailable())
        {
            return true;
        }
        return SystemTray.isSupported();
    }

    public static synchronized NativeSystemTray getSystemTray()
    {
        if (!isSupported())
        {
            throw new UnsupportedOperationException("SystemTray wird nicht unterstützt.");
        }
        if (instance == null)
        {
            instance = new NativeSystemTray();
        }
        return instance;
    }

    static synchronized boolean isLinuxNativeAvailable()
    {
        if (useLinuxNative != null)
        {
            return useLinuxNative;
        }
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("linux"))
        {
            try
            {
                // Prüfen, ob GTK und AppIndicator geladen werden können
                NativeTrayIcon.Gtk.INSTANCE.gtk_init(0, null);
                Object indicator = NativeTrayIcon.AppIndicator.INSTANCE;
                useLinuxNative = (indicator != null);
            }
            catch (Throwable t)
            {
                useLinuxNative = false;
            }
        }
        else
        {
            useLinuxNative = false;
        }
        return useLinuxNative;
    }

    public void add(NativeTrayIcon trayIcon) throws AWTException
    {
        if (trayIcon == null) throw new NullPointerException("TrayIcon darf nicht null sein");
        if (icons.contains(trayIcon)) return;

        if (isLinuxNativeAvailable())
        {
            trayIcon.installLinux();
        }
        else
        {
            trayIcon.installAwt();
        }
        icons.add(trayIcon);
    }

    public void remove(NativeTrayIcon trayIcon)
    {
        if (trayIcon == null || !icons.contains(trayIcon)) return;

        if (isLinuxNativeAvailable())
        {
            trayIcon.removeLinux();
        }
        else
        {
            trayIcon.removeAwt();
        }
        icons.remove(trayIcon);
    }

    public NativeTrayIcon[] getTrayIcons()
    {
        return icons.toArray(new NativeTrayIcon[0]);
    }
}
