package com.example.uhf.print;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/**
 * مدير الطباعة الاحترافية لتقارير MIRA ID
 */
public class ReportPrintManager {
    private static final String TAG = "ReportPrintManager";

    private static Activity resolveActivity(Context context) {
        Context current = context;
        int depth = 0;
        while (current != null && depth < 10) {
            if (current instanceof Activity) {
                Activity act = (Activity) current;
                if (!act.isFinishing() && !act.isDestroyed()) {
                    return act;
                }
                return null;
            }
            if (current instanceof ContextWrapper) {
                current = ((ContextWrapper) current).getBaseContext();
            } else {
                break;
            }
            depth++;
        }
        return null;
    }

    /**
     * طباعة تقرير HTML عبر Activity صالحة
     */
    public static void printHtmlReport(Context context, String htmlContent, String jobName) {
        try {
            Activity activity = resolveActivity(context);
            if (activity == null) {
                Log.w(TAG, "Cannot print HTML report: valid Activity context not found");
                return;
            }

            String safeJobName = (jobName != null && !jobName.trim().isEmpty())
                    ? jobName.trim()
                    : "MIRA_Report";

            WebView webView = new WebView(activity);
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    try {
                        Activity targetActivity = resolveActivity(view.getContext());
                        if (targetActivity == null) {
                            targetActivity = resolveActivity(activity);
                        }
                        if (targetActivity == null) {
                            Log.w(TAG, "Print aborted: target Activity is null or finishing");
                            return;
                        }

                        PrintManager printManager = (PrintManager) targetActivity.getSystemService(Context.PRINT_SERVICE);
                        if (printManager != null) {
                            PrintDocumentAdapter printAdapter = view.createPrintDocumentAdapter(safeJobName);
                            PrintAttributes attributes = new PrintAttributes.Builder()
                                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                    .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 600, 600))
                                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                    .build();
                            printManager.print(safeJobName, printAdapter, attributes);
                        }
                    } catch (Throwable e) {
                        Log.e(TAG, "onPageFinished print error: " + e.getMessage(), e);
                        Toast.makeText(activity, "تعذر بدء الطباعة", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            webView.loadDataWithBaseURL(null, htmlContent != null ? htmlContent : "", "text/html", "UTF-8", null);

        } catch (Throwable e) {
            Log.e(TAG, "Print HTML error: " + e.getMessage(), e);
        }
    }

    /**
     * إنشاء HTML احترافي للتقرير
     */
    public static String generateReportHtml(JSONObject data, String reportType,
                                           String orgName, String branchName,
                                           String fromDate, String toDate,
                                           boolean isArabic) {
        StringBuilder html = new StringBuilder();
        String direction = isArabic ? "rtl" : "ltr";
        String textAlign = isArabic ? "right" : "left";

        html.append("<!DOCTYPE html><html dir='").append(direction).append("'><head><meta charset='utf-8'>")
            .append("<style>")
            .append("@page { size: A4; margin: 15mm; }")
            .append("body { font-family: 'Segoe UI', Tahoma, Arial, sans-serif; direction: ").append(direction)
            .append("; text-align: ").append(textAlign).append("; margin: 0; padding: 20px; color: #1a1a2e; }")
            .append(".header { text-align: center; border-bottom: 3px solid #1a237e; padding-bottom: 15px; margin-bottom: 20px; }")
            .append(".org-name { font-size: 24px; font-weight: bold; color: #1a237e; margin: 0; }")
            .append(".branch-name { font-size: 16px; color: #555; margin: 5px 0 0 0; }")
            .append(".report-title { font-size: 20px; font-weight: bold; color: #333; margin: 10px 0 5px 0; }")
            .append(".report-meta { font-size: 12px; color: #777; margin: 0; }")
            .append(".filters-box { background: #f5f5f5; border: 1px solid #ddd; border-radius: 5px; padding: 10px; margin: 15px 0; font-size: 11px; color: #555; }")
            .append("table { width: 100%; border-collapse: collapse; margin-top: 15px; }")
            .append("th { background: #1a237e; color: white; padding: 10px; font-size: 12px; text-align: center; }")
            .append("td { padding: 8px; border: 1px solid #ddd; font-size: 11px; text-align: center; }")
            .append("tr:nth-child(even) { background: #f9f9f9; }")
            .append(".footer { margin-top: 30px; text-align: center; font-size: 10px; color: #999; border-top: 1px solid #ccc; padding-top: 10px; }")
            .append(".logo { text-align: center; margin-bottom: 15px; }")
            .append(".logo span { font-size: 40px; }")
            .append("@media print { .no-print { display: none; } }")
            .append("</style></head><body>");

        html.append("<div class='logo'><span>💎</span></div>");

        html.append("<div class='header'>")
            .append("<h1 class='org-name'>").append(orgName != null ? orgName : "MIRA System").append("</h1>")
            .append("<p class='branch-name'>").append(branchName != null ? branchName : "").append("</p>")
            .append("<h2 class='report-title'>").append(reportType != null ? reportType : "").append("</h2>")
            .append("<p class='report-meta'>")
            .append(isArabic ? "تاريخ الإنشاء: " : "Generated: ")
            .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
            .append("</p>")
            .append("</div>");

        html.append("<div class='filters-box'>")
            .append("<strong>").append(isArabic ? "الفترة: " : "Period: ").append("</strong>")
            .append(fromDate != null ? fromDate : "").append(" → ").append(toDate != null ? toDate : "")
            .append("</div>");

        html.append("<table><thead><tr>");

        JSONArray items = extractItemsArray(data);
        if (items != null && items.length() > 0) {
            JSONObject firstItem = items.optJSONObject(0);
            if (firstItem != null) {
                Iterator<String> keys = firstItem.keys();
                while (keys.hasNext()) {
                    html.append("<th>").append(keys.next()).append("</th>");
                }
            }
        } else {
            html.append("<th>").append(isArabic ? "المفتاح" : "Key").append("</th>")
                .append("<th>").append(isArabic ? "القيمة" : "Value").append("</th>");
        }
        html.append("</tr></thead><tbody>");

        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) {
                    html.append("<tr>");
                    Iterator<String> keys = item.keys();
                    while (keys.hasNext()) {
                        String value = item.optString(keys.next(), "");
                        html.append("<td>").append(value).append("</td>");
                    }
                    html.append("</tr>");
                }
            }
        } else if (data != null) {
            Iterator<String> keys = data.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                String value = data.optString(key, "");
                html.append("<tr><td>").append(key).append("</td><td>").append(value).append("</td></tr>");
            }
        }

        html.append("</tbody></table>");

        html.append("<div class='footer'>")
            .append(isArabic ? "نظام MIRA لإدارة المجوهرات - تقرير آلي" : "MIRA Jewelry Management System - Automated Report")
            .append("</div>");

        html.append("</body></html>");

        return html.toString();
    }

    /**
     * طباعة PDF مباشرة عبر Activity صالحة
     */
    public static void printPdfReport(Context context, JSONObject data, String reportType,
                                      String orgName, String branchName,
                                      String fromDate, String toDate, boolean isArabic) {
        try {
            Activity activity = resolveActivity(context);
            if (activity == null) {
                Log.w(TAG, "Cannot print PDF report: valid Activity context not found");
                return;
            }

            PrintManager printManager = (PrintManager) activity.getSystemService(Context.PRINT_SERVICE);
            if (printManager == null) return;

            String safeType = (reportType != null && !reportType.trim().isEmpty())
                    ? reportType.trim()
                    : "Report";
            String jobName = "MIRA_Report_" + safeType;

            PrintDocumentAdapter printAdapter = new PrintDocumentAdapter() {
                @Override
                public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                                   CancellationSignal cancellationSignal,
                                   LayoutResultCallback callback, Bundle extras) {
                    if (cancellationSignal != null && cancellationSignal.isCanceled()) {
                        callback.onLayoutCancelled();
                        return;
                    }
                    callback.onLayoutFinished(new PrintDocumentInfo.Builder(jobName + ".pdf")
                            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                            .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                            .build(), true);
                }

                @Override
                public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                                  CancellationSignal cancellationSignal, WriteResultCallback callback) {
                    PdfDocument document = null;
                    try {
                        document = new PdfDocument();

                        int pageWidth = 595;
                        int pageHeight = 842;
                        int pageNumber = 1;
                        PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create();
                        PdfDocument.Page page = document.startPage(pageInfo);
                        Canvas canvas = page.getCanvas();

                        Paint paint = new Paint();
                        paint.setAntiAlias(true);

                        paint.setColor(Color.parseColor("#1a237e"));
                        paint.setTextSize(22);
                        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
                        canvas.drawText(orgName != null ? orgName : "MIRA System", 30, 40, paint);

                        paint.setTextSize(16);
                        paint.setColor(Color.DKGRAY);
                        canvas.drawText(safeType, 30, 70, paint);

                        paint.setTextSize(12);
                        paint.setColor(Color.GRAY);
                        canvas.drawText("Period: " + (fromDate != null ? fromDate : "") + " to " + (toDate != null ? toDate : ""), 30, 95, paint);

                        paint.setColor(Color.LTGRAY);
                        canvas.drawLine(30, 120, pageWidth - 30, 120, paint);

                        int yPosition = 150;
                        JSONArray items = extractItemsArray(data);

                        if (items != null) {
                            for (int i = 0; i < items.length(); i++) {
                                JSONObject item = items.optJSONObject(i);
                                if (item == null) continue;

                                paint.setTextSize(11);
                                paint.setColor(Color.DKGRAY);

                                Iterator<String> keys = item.keys();
                                while (keys.hasNext()) {
                                    if (yPosition > pageHeight - 50) {
                                        document.finishPage(page);
                                        pageNumber++;
                                        pageInfo = new PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create();
                                        page = document.startPage(pageInfo);
                                        canvas = page.getCanvas();
                                        yPosition = 50;
                                    }

                                    String key = keys.next();
                                    String value = item.optString(key, "");
                                    canvas.drawText(key + ": " + value, 30, yPosition, paint);
                                    yPosition += 18;
                                }
                                yPosition += 10;
                            }
                        }

                        document.finishPage(page);
                        try (FileOutputStream fos = new FileOutputStream(destination.getFileDescriptor())) {
                            document.writeTo(fos);
                        }
                        document.close();
                        document = null;

                        callback.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});

                    } catch (Exception e) {
                        Log.e(TAG, "PDF print error: " + e.getMessage(), e);
                        if (document != null) {
                            try {
                                document.close();
                            } catch (Exception ignored) {}
                        }
                        callback.onWriteFailed(e.getMessage());
                    }
                }
            };

            PrintAttributes attributes = new PrintAttributes.Builder()
                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                    .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 600, 600))
                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                    .build();

            printManager.print(jobName, printAdapter, attributes);
        } catch (Throwable e) {
            Log.e(TAG, "printPdfReport error: " + e.getMessage(), e);
        }
    }

    /**
     * استخراج مصفوفة العناصر
     */
    private static JSONArray extractItemsArray(JSONObject data) {
        if (data == null) return null;

        String[] keys = {"items", "data", "items_list", "invoices", "sales",
                        "inventory", "movements", "transfers", "users", "gate_logs",
                        "branches", "journal_entries", "reorder_items"};

        for (String key : keys) {
            JSONArray arr = data.optJSONArray(key);
            if (arr != null && arr.length() > 0) return arr;
        }

        JSONObject dataObj = data.optJSONObject("data");
        if (dataObj != null) {
            for (String key : keys) {
                JSONArray arr = dataObj.optJSONArray(key);
                if (arr != null && arr.length() > 0) return arr;
            }
        }

        return null;
    }
}
