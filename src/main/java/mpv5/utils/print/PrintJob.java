/*
 *  This file is part of YaBS.
 *
 *  YaBS is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  YaBS is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.utils.print;

import java.awt.Desktop;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.print.Doc;
import javax.print.DocFlavor;
import javax.print.DocPrintJob;
import javax.print.PrintException;
import javax.print.PrintService;
import javax.print.PrintServiceLookup;
import javax.print.ServiceUI;
import javax.print.SimpleDoc;
import javax.print.attribute.Attribute;
import javax.print.attribute.HashPrintRequestAttributeSet;
import mpv5.db.common.DatabaseObject;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.export.Export;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.files.FileReaderWriter;
import mpv5.utils.jobs.Waiter;
import mpv5.utils.text.TypeConversion;

/**
 *
 * 
 */
public class PrintJob implements Waiter {

    private PrintService prservDflt;
    private PrintService[] prservices;
    int idxPrintService = -1;
    private HashPrintRequestAttributeSet aset;
    private DocFlavor flavor;

//    public PrintJob() {
//        aset = new HashPrintRequestAttributeSet();
//        aset.add(MediaSizeName.ISO_A4);
//        this.flavor = DocFlavor.INPUT_STREAM.AUTOSENSE;
//        prservDflt = PrintServiceLookup.lookupDefaultPrintService();
////        prservices = PrintServiceLookup.lookupPrintServices(flavor, aset);
//        prservices = PrintServiceLookup.lookupPrintServices(null, aset);
//    }
//
//    public PrintJob(DocFlavor flavor) {
//        aset = new HashPrintRequestAttributeSet();
//        aset.add(MediaSizeName.ISO_A4);
//        this.flavor = flavor;
//        prservDflt = PrintServiceLookup.lookupDefaultPrintService();
//        prservices = PrintServiceLookup.lookupPrintServices(flavor, aset);
//
//    }
    /**
     * Prints files and determines the type by the file extension.
     * May print through the default application for the given filetype or by
     * printer lookup, depending on the user settings.
     * @param filelist
     */
    public void print(ArrayList<File> filelist) {

        if (TypeConversion.stringToBoolean(LocalSettings.getProperty(LocalSettings.PRINT_DEVAPP))
                && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.PRINT)
                && filelist.size() == 1) {
            try {
                for (File f : filelist) {
                    Desktop.getDesktop().print(f);
                }
            } catch (IOException ex) {
                Log.Debug(this, ex.getMessage());
//                printOldStyle(filelist);
                for (File f : filelist) {
                    String filename = f.getName();
                    try {
                        new PrintJob2(f, (filename.lastIndexOf(".") == -1) ? "" : filename.substring(filename.lastIndexOf(".") + 1, filename.length()));
                    } catch (Exception ex1) {
                        Log.Debug(ex1);
                        Popup.error(ex1);
                    }
                }
            }
        } else {
//            printOldStyle(filelist);
            for (File f : filelist) {
                String filename = f.getName();
                try {
                    new PrintJob2(f, (filename.lastIndexOf(".") == -1) ? "" : filename.substring(filename.lastIndexOf(".") + 1, filename.length()));
                } catch (Exception ex1) {
                    Log.Debug(ex1);
                    Popup.error(ex1);
                }
            }
        }
    }

    /**
     * Prints textfiles containing the given {@link databaseObject}s information
     * @param dbobjarr
     */
    public void printl(List<DatabaseObject> dbobjarr) {

        File file = FileDirectoryHandler.getTempFile("txt");
        if (dbobjarr != null && dbobjarr.size() > 0) {
            FileReaderWriter rw = new FileReaderWriter(file);

            rw.writeOnce("" + dbobjarr.get(0).getDbIdentity().toUpperCase());
            rw.write("");
            rw.write(dbobjarr.get(0).__getCname());
            rw.write("");

            for (int i = 0; i < dbobjarr.size(); i++) {
                DatabaseObject databaseObject = dbobjarr.get(i);
                List<String[]> data = databaseObject.getValues();

                for (int h = 0; h < data.size(); h++) {
                    rw.write(data.get(h)[0] + ": " + data.get(h)[1]);
                }
            }
        }

        Log.Debug(file);
        try {
            print(file);
        } catch (FileNotFoundException fileNotFoundException) {
            Log.Debug(this, fileNotFoundException);
        } catch (PrintException printException) {
            Log.Debug(this, printException);
        }
    }

    @SuppressWarnings("unchecked")
    public void print(DatabaseObject dbobj) {
        ArrayList list = new ArrayList();
        list.add(dbobj);
        printl(list);
    }

    /*
     * Prints a File
     */
    public void print(File file) throws FileNotFoundException, PrintException {
        ArrayList<File> list = new ArrayList<File>();
        list.add(file);
        print(list);
    }

    /*
     * Prints a mp4.interfaces.Printable Object
     */
    public void print(Printable printable) {
        this.flavor = printable.getFlavor();
        try {
            print(printable.getFile());
        } catch (FileNotFoundException fileNotFoundException) {
            Log.Debug(this, fileNotFoundException);
        } catch (PrintException printException) {
            Log.Debug(this, printException);
        }

    }


    /*
     * Prints a File or mp4.interfaces.Printable Object
     */
    @Override
    public void set(Object object, Exception e) {
        try {
            try {
                print((Printable) object);
            } catch (ClassCastException ex) {
                try {
                    print(((Export) object).getTargetFile());
                } catch (ClassCastException fileNotFoundException) {
                    print((File) object);
                }
            }
        } catch (FileNotFoundException fileNotFoundException) {
            Log.Debug(this, fileNotFoundException);
        } catch (PrintException printException) {
            Log.Debug(this, printException);
        }
    }
}
