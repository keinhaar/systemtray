package de.exware.systemtray;

import java.awt.AWTException;
import java.awt.CheckboxMenuItem;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Menu;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.ItemEvent;
import java.awt.event.ItemListener;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import com.sun.jna.Callback;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;

/**
 *  
 */
public class NativeTrayIcon
{
    // --- JNA Native Interfaces ---
    interface Gtk extends Library
    {
        Gtk INSTANCE = Native.load("gtk-3", Gtk.class);
        void gtk_init(int argc, String[] argv);
        void gtk_main();
        Pointer gtk_menu_new();
        Pointer gtk_menu_item_new_with_label(String label);
        Pointer gtk_check_menu_item_new_with_label(String label);
        void gtk_check_menu_item_set_active(Pointer check_menu_item, boolean is_active);
        boolean gtk_check_menu_item_get_active(Pointer check_menu_item);
        Pointer gtk_separator_menu_item_new();
        void gtk_menu_shell_append(Pointer menu_shell, Pointer child);
        void gtk_menu_item_set_submenu(Pointer menu_item, Pointer submenu);
        void gtk_widget_set_sensitive(Pointer widget, boolean sensitive);
        void gtk_widget_show_all(Pointer widget);
    }

    interface GObject extends Library
    {
        GObject INSTANCE = Native.load("gobject-2.0", GObject.class);

        interface GCallback extends Callback
        {
            void callback(Pointer widget, Pointer data);
        }

        long g_signal_connect_data(Pointer instance, String detailed_signal, GCallback c_handler, Pointer data,
            Pointer destroy_data, int connect_flags);
    }

    interface AppIndicator extends Library
    {
        AppIndicator INSTANCE = loadLib();

        static AppIndicator loadLib()
        {
            try
            {
                return Native.load("ayatana-appindicator3", AppIndicator.class);
            }
            catch (UnsatisfiedLinkError e)
            {
                return Native.load("appindicator3", AppIndicator.class);
            }
        }

        Pointer app_indicator_new(String id, String icon_name, int category);
        void app_indicator_set_status(Pointer self, int status);
        void app_indicator_set_icon_full(Pointer self, String icon_name, String icon_desc);
        void app_indicator_set_menu(Pointer self, Pointer menu);
        void app_indicator_set_secondary_activate_target(Pointer self, Pointer menuitem);
        void app_indicator_set_title(Pointer self, String title);
    }

    // --- Felder wie bei java.awt.TrayIcon ---
    private Image image;
    private String tooltip;
    private PopupMenu popup;
    private boolean autoSize;
    private final List<ActionListener> actionListeners = new ArrayList<>();

    // --- Backend-Referenzen ---
    private TrayIcon awtTrayIcon;
    private Pointer linuxIndicator;
    private final List<GObject.GCallback> gcProtector = new ArrayList<>();
    private static boolean gtkThreadStarted = false;

    public NativeTrayIcon(Image image)
    {
        this(image, null, null);
    }

    public NativeTrayIcon(Image image, String tooltip)
    {
        this(image, tooltip, null);
    }

    public NativeTrayIcon(Image image, String tooltip, PopupMenu popup)
    {
        if (image == null) throw new IllegalArgumentException("Image darf nicht null sein");
        this.image = image;
        this.tooltip = tooltip;
        this.popup = popup;
    }

    // --- Standard AWT-Methoden ---
    public void setImage(Image image)
    {
        if (image == null) throw new NullPointerException("Image darf nicht null sein");
        this.image = image;
        if (awtTrayIcon != null) awtTrayIcon.setImage(image);
        if (linuxIndicator != null) updateLinuxIcon();
    }

    public Image getImage()
    {
        return image;
    }

    public void setToolTip(String tooltip)
    {
        this.tooltip = tooltip;
        if (awtTrayIcon != null) {
            awtTrayIcon.setToolTip(tooltip);
        }
        if (linuxIndicator != null) {
            String text = (tooltip != null) ? tooltip : "";
            AppIndicator.INSTANCE.app_indicator_set_title(linuxIndicator, text);
        }
    }

    public String getToolTip()
    {
        return tooltip;
    }

    public void setPopupMenu(PopupMenu popup)
    {
        this.popup = popup;
        if (awtTrayIcon != null) awtTrayIcon.setPopupMenu(popup);
        if (linuxIndicator != null) rebuildLinuxMenu();
    }

    public PopupMenu getPopupMenu()
    {
        return popup;
    }

    public void setImageAutoSize(boolean autoSize)
    {
        this.autoSize = autoSize;
        if (awtTrayIcon != null) awtTrayIcon.setImageAutoSize(autoSize);
    }

    public boolean isImageAutoSize()
    {
        return autoSize;
    }

    public synchronized void addActionListener(ActionListener listener)
    {
        if (listener == null) return;
        actionListeners.add(listener);
        if (awtTrayIcon != null) awtTrayIcon.addActionListener(listener);
    }

    public synchronized void removeActionListener(ActionListener listener)
    {
        if (listener == null) return;
        actionListeners.remove(listener);
        if (awtTrayIcon != null) awtTrayIcon.removeActionListener(listener);
    }

    // --- Interne AWT-Delegation (Windows / macOS) ---
    void installAwt() throws AWTException
    {
        awtTrayIcon = new TrayIcon(image, tooltip, popup);
        awtTrayIcon.setImageAutoSize(autoSize);
        for (ActionListener l : actionListeners)
        {
            awtTrayIcon.addActionListener(l);
        }
        SystemTray.getSystemTray().add(awtTrayIcon);
    }

    void removeAwt()
    {
        if (awtTrayIcon != null)
        {
            SystemTray.getSystemTray().remove(awtTrayIcon);
            awtTrayIcon = null;
        }
    }

    // --- Interne Linux-GTK-Übersetzung ---
    void installLinux()
    {
        String id = "java-tray-" + System.identityHashCode(this);
        linuxIndicator = AppIndicator.INSTANCE.app_indicator_new(id, "application-x-executable", 0);
        updateLinuxIcon();
        rebuildLinuxMenu();
        String text = (tooltip != null) ? tooltip : "";
        AppIndicator.INSTANCE.app_indicator_set_title(linuxIndicator, text);
        AppIndicator.INSTANCE.app_indicator_set_status(linuxIndicator, 1);

        synchronized (NativeTrayIcon.class)
        {
            if (!gtkThreadStarted)
            {
                gtkThreadStarted = true;
                Thread t = new Thread(Gtk.INSTANCE::gtk_main, "GTK-Tray-Loop");
                t.setDaemon(true);
                t.start();
            }
        }
    }

    void removeLinux()
    {
        if (linuxIndicator != null)
        {
            AppIndicator.INSTANCE.app_indicator_set_status(linuxIndicator, 0);
            linuxIndicator = null;
            gcProtector.clear();
        }
    }

    private void updateLinuxIcon()
    {
        try
        {
            BufferedImage bImg = toBufferedImage(image);
            File tempFile = File.createTempFile("native-tray-", ".png");
            tempFile.deleteOnExit();
            ImageIO.write(bImg, "png", tempFile);
            AppIndicator.INSTANCE.app_indicator_set_icon_full(linuxIndicator, tempFile.getAbsolutePath(),
                tooltip != null ? tooltip : "Java Application");
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    private Pointer firstGtkMenuItem = null;

    private void rebuildLinuxMenu()
    {
        gcProtector.clear();
        firstGtkMenuItem = null;
        Gtk gtk = Gtk.INSTANCE;
        Pointer gtkMenu = gtk.gtk_menu_new();

        if (popup != null)
        {
            populateGtkMenu(gtkMenu, popup);
        }

        gtk.gtk_widget_show_all(gtkMenu);
        AppIndicator.INSTANCE.app_indicator_set_menu(linuxIndicator, gtkMenu);

        // Ersten Menüpunkt als Ziel für die mittlere Maustaste setzen
        if (firstGtkMenuItem != null)
        {
            AppIndicator.INSTANCE.app_indicator_set_secondary_activate_target(linuxIndicator, firstGtkMenuItem);
        }
    }

    private void populateGtkMenu(Pointer gtkMenu, Menu awtMenu)
    {
        Gtk gtk = Gtk.INSTANCE;
        GObject gobj = GObject.INSTANCE;
        boolean isRootMenu = (awtMenu == this.popup);

        for (int i = 0; i < awtMenu.getItemCount(); i++)
        {
            MenuItem item = awtMenu.getItem(i);
            String label = item.getLabel();

            if ("-".equals(label))
            {
                gtk.gtk_menu_shell_append(gtkMenu, gtk.gtk_separator_menu_item_new());
            }
            else if (item instanceof CheckboxMenuItem)
            {
                CheckboxMenuItem cbItem = (CheckboxMenuItem) item;
                Pointer gtkCheck = gtk.gtk_check_menu_item_new_with_label(label);
                gtk.gtk_check_menu_item_set_active(gtkCheck, cbItem.getState());
                gtk.gtk_widget_set_sensitive(gtkCheck, cbItem.isEnabled());

                if (isRootMenu && firstGtkMenuItem == null)
                {
                    firstGtkMenuItem = gtkCheck;
                }

                GObject.GCallback cb = (w, d) -> {
                    boolean active = gtk.gtk_check_menu_item_get_active(gtkCheck);
                    cbItem.setState(active);
                    ItemEvent event = new ItemEvent(cbItem, ItemEvent.ITEM_STATE_CHANGED, cbItem,
                        active ? ItemEvent.SELECTED : ItemEvent.DESELECTED);
                    for (ItemListener l : cbItem.getItemListeners())
                    {
                        l.itemStateChanged(event);
                    }
                };
                gcProtector.add(cb);
                gobj.g_signal_connect_data(gtkCheck, "toggled", cb, null, null, 0);
                gtk.gtk_menu_shell_append(gtkMenu, gtkCheck);
            }
            else if (item instanceof Menu)
            {
                Menu subAwtMenu = (Menu) item;
                Pointer gtkSubItem = gtk.gtk_menu_item_new_with_label(label);
                gtk.gtk_widget_set_sensitive(gtkSubItem, subAwtMenu.isEnabled());
                Pointer gtkSubMenu = gtk.gtk_menu_new();
                populateGtkMenu(gtkSubMenu, subAwtMenu);
                gtk.gtk_menu_item_set_submenu(gtkSubItem, gtkSubMenu);
                gtk.gtk_menu_shell_append(gtkMenu, gtkSubItem);
            }
            else
            {
                Pointer gtkItem = gtk.gtk_menu_item_new_with_label(label);
                gtk.gtk_widget_set_sensitive(gtkItem, item.isEnabled());

                if (isRootMenu && firstGtkMenuItem == null)
                {
                    firstGtkMenuItem = gtkItem;
                }

                GObject.GCallback cb = (w, d) -> {
                    ActionEvent event = new ActionEvent(item, ActionEvent.ACTION_PERFORMED, item.getActionCommand());
                    for (ActionListener l : item.getActionListeners())
                    {
                        l.actionPerformed(event);
                    }
                };
                gcProtector.add(cb);
                gobj.g_signal_connect_data(gtkItem, "activate", cb, null, null, 0);
                gtk.gtk_menu_shell_append(gtkMenu, gtkItem);
            }
        }
    }

    private static BufferedImage toBufferedImage(Image img)
    {
        if (img instanceof BufferedImage)
        {
            return (BufferedImage) img;
        }
        int width = img.getWidth(null);
        int height = img.getHeight(null);
        if (width <= 0 || height <= 0)
        {
            new javax.swing.ImageIcon(img);
            width = Math.max(16, img.getWidth(null));
            height = Math.max(16, img.getHeight(null));
        }
        BufferedImage bimage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D bGr = bimage.createGraphics();
        bGr.drawImage(img, 0, 0, null);
        bGr.dispose();
        return bimage;
    }
}
