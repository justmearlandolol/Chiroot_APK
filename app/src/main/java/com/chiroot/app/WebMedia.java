package com.chiroot.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ContextMenu;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.UUID;

public final class WebMedia {
    static final int FILE_REQUEST = 4601;
    static final int CAMERA_REQUEST = 4602;
    static final int CAMERA_PERMISSION = 4603;
    static final int MAX_IMAGE = 16 * 1024 * 1024;
    final Activity activity;
    final WebView web;
    ValueCallback<Uri[]> fileCallback;
    PermissionRequest cameraRequest;
    Runnable cameraAction;
    AlertDialog dialog;
    String filePage;
    File cameraFile;
    Uri cameraUri;
    boolean closed;

    WebMedia(Activity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        web.setOnCreateContextMenuListener(this::contextMenu);
    }

    static boolean trusted(String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        return "https".equalsIgnoreCase(uri.getScheme())
                && ("www.chiroot.my.id".equalsIgnoreCase(uri.getHost())
                || "chiroot.my.id".equalsIgnoreCase(uri.getHost()))
                && (uri.getPort() == -1 || uri.getPort() == 443);
    }

    boolean active() {
        return !closed && !activity.isFinishing() && trusted(web.getUrl());
    }

    void message(String text) {
        if (!closed) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    void permission(PermissionRequest request) {
        if (!active() || !trusted(request.getOrigin().toString())
                || !Arrays.asList(request.getResources()).contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                || cameraRequest != null || cameraAction != null) {
            request.deny();
            return;
        }
        cameraRequest = request;
        cameraAction = () -> {
            PermissionRequest pending = cameraRequest;
            cameraRequest = null;
            if (pending != null) {
                if (active()) pending.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                else pending.deny();
            }
        };
        requestCamera();
    }

    void permissionCanceled(PermissionRequest request) {
        if (cameraRequest == request) {
            cameraRequest = null;
            cameraAction = null;
        }
    }

    void requestCamera() {
        if (activity.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            Runnable action = cameraAction;
            cameraAction = null;
            if (action != null) action.run();
        } else {
            activity.requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    boolean permissionResult(int code, int[] results) {
        if (code != CAMERA_PERMISSION) return false;
        Runnable action = cameraAction;
        cameraAction = null;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && active()) {
            if (action != null) action.run();
        } else {
            if (cameraRequest != null) cameraRequest.deny();
            cameraRequest = null;
            finishFile(null);
            message("Izin kamera tidak diberikan.");
        }
        return true;
    }

    boolean choose(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (fileCallback != null || cameraAction != null || !active()) {
            callback.onReceiveValue(null);
            return true;
        }
        fileCallback = callback;
        filePage = web.getUrl();
        String[] types = MainActivity.mimeTypes(params.getAcceptTypes());
        boolean images = types.length == 0;
        for (String type : types) {
            if (type.equals("*/*") || type.startsWith("image/")) images = true;
        }
        if (!images) {
            pick(params, types);
            return true;
        }
        if (params.isCaptureEnabled()) {
            camera();
            return true;
        }
        dialog = new AlertDialog.Builder(activity, MainActivity.DIALOG_THEME)
                .setItems(new String[]{"Pilih file", "Buka kamera", "Tempel gambar"}, (d, which) -> {
                    dialog = null;
                    if (which == 0) pick(params, types);
                    else if (which == 1) camera();
                    else {
                        Uri uri = clipboardImage();
                        if (uri == null) message("Clipboard tidak berisi gambar.");
                        finishFile(uri == null ? null : new Uri[]{uri});
                    }
                })
                .setOnCancelListener(d -> finishFile(null))
                .show();
        return true;
    }

    void pick(WebChromeClient.FileChooserParams params, String[] types) {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(types.length == 1 ? types[0] : "*/*");
        if (types.length > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, types);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE);
        try {
            activity.startActivityForResult(intent, FILE_REQUEST);
        } catch (RuntimeException e) {
            finishFile(null);
            message("Tidak ada aplikasi pemilih file.");
        }
    }

    void camera() {
        cameraAction = () -> {
            if (!active()) {
                finishFile(null);
                return;
            }
            try {
                cameraFile = newFile("jpg");
                cameraUri = uriFor(cameraFile);
                Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                        .putExtra(MediaStore.EXTRA_OUTPUT, cameraUri)
                        .setClipData(ClipData.newRawUri("Foto", cameraUri))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                activity.startActivityForResult(intent, CAMERA_REQUEST);
            } catch (Exception e) {
                clearCamera(true);
                finishFile(null);
                message("Kamera tidak dapat dibuka.");
            }
        };
        requestCamera();
    }

    boolean result(int code, int result, Intent data) {
        if (code == FILE_REQUEST) {
            finishFile(MainActivity.pickedUris(result, data));
            return true;
        }
        if (code != CAMERA_REQUEST) return false;
        boolean success = result == Activity.RESULT_OK && cameraFile != null && cameraFile.length() > 0;
        Uri uri = success ? cameraUri : null;
        clearCamera(!success);
        finishFile(uri == null ? null : new Uri[]{uri});
        return true;
    }

    void clearCamera(boolean delete) {
        if (cameraUri != null) activity.revokeUriPermission(cameraUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (delete && cameraFile != null) cameraFile.delete();
        cameraFile = null;
        cameraUri = null;
    }

    void finishFile(Uri[] uris) {
        ValueCallback<Uri[]> callback = fileCallback;
        fileCallback = null;
        String page = filePage;
        filePage = null;
        if (callback != null) callback.onReceiveValue(active() && web.getUrl().equals(page) ? uris : null);
    }

    Uri clipboardImage() {
        try {
            ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = manager.getPrimaryClip();
            if (clip == null) return null;
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri == null || !"content".equals(uri.getScheme())) continue;
                String mime = activity.getContentResolver().getType(uri);
                if (mime != null && mime.startsWith("image/")) return uri;
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    void contextMenu(ContextMenu menu, android.view.View view, ContextMenu.ContextMenuInfo info) {
        if (!active()) return;
        WebView.HitTestResult hit = web.getHitTestResult();
        if (hit == null) return;
        if (hit.getType() == WebView.HitTestResult.IMAGE_TYPE || hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            String source = hit.getExtra();
            if (source != null) menu.add("Salin gambar").setOnMenuItemClickListener(item -> {
                copyImage(source);
                return true;
            });
        }
        if (hit.getType() == WebView.HitTestResult.EDIT_TEXT_TYPE) {
            menu.add("Tempel gambar").setOnMenuItemClickListener(item -> {
                pasteImage();
                return true;
            });
        }
    }

    File newFile(String extension) throws java.io.IOException {
        File directory = new File(activity.getCacheDir(), "web-media");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new java.io.IOException();
        return File.createTempFile("image-", "." + extension, directory);
    }

    Uri uriFor(File file) {
        return new Uri.Builder().scheme("content").authority(activity.getPackageName() + ".media")
                .appendPath(file.getName()).build();
    }

    byte[] readImage(InputStream input) throws java.io.IOException {
        try (InputStream stream = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (out.size() + count > MAX_IMAGE) throw new java.io.IOException("Gambar terlalu besar");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }

    void copyImage(String source) {
        String page = web.getUrl();
        String cookies = CookieManager.getInstance().getCookie(source);
        String agent = web.getSettings().getUserAgentString();
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                byte[] bytes;
                if (source.startsWith("data:image/") && source.length() <= MAX_IMAGE * 2) {
                    int comma = source.indexOf(',');
                    if (comma < 0 || !source.substring(0, comma).endsWith(";base64")) throw new java.io.IOException();
                    bytes = Base64.decode(source.substring(comma + 1), Base64.DEFAULT);
                } else {
                    if (!"https".equalsIgnoreCase(Uri.parse(source).getScheme())) throw new java.io.IOException();
                    connection = (HttpURLConnection) new URL(source).openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(15000);
                    connection.setRequestProperty("User-Agent", agent);
                    if (cookies != null) connection.setRequestProperty("Cookie", cookies);
                    if (connection.getResponseCode() != 200) throw new java.io.IOException();
                    bytes = readImage(connection.getInputStream());
                }
                if (bytes.length > MAX_IMAGE) throw new java.io.IOException();
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                String mime = options.outMimeType;
                if (mime == null || !mime.startsWith("image/")) throw new java.io.IOException();
                String extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                if (extension == null) throw new java.io.IOException();
                File file = newFile(extension);
                try (FileOutputStream output = new FileOutputStream(file)) {
                    output.write(bytes);
                }
                activity.runOnUiThread(() -> {
                    if (!active() || !page.equals(web.getUrl())) {
                        file.delete();
                        return;
                    }
                    ClipboardManager manager = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    manager.setPrimaryClip(ClipData.newUri(activity.getContentResolver(), "Gambar", uriFor(file)));
                    message("Gambar disalin.");
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> message("Gambar tidak dapat disalin."));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "copy-image").start();
    }

    void pasteImage() {
        Uri uri = clipboardImage();
        if (uri == null) {
            message("Clipboard tidak berisi gambar.");
            return;
        }
        String page = web.getUrl();
        String mime = activity.getContentResolver().getType(uri);
        String target = UUID.randomUUID().toString();
        web.evaluateJavascript("window.__chirootPasteTarget={id:" + JSONObject.quote(target) + ",element:document.activeElement}", null);
        new Thread(() -> {
            try {
                byte[] bytes = readImage(activity.getContentResolver().openInputStream(uri));
                String encoded = Base64.encodeToString(bytes, Base64.NO_WRAP);
                activity.runOnUiThread(() -> {
                    if (!active() || !page.equals(web.getUrl())) return;
                    web.evaluateJavascript("(function(){var t=window.__chirootPasteTarget;delete window.__chirootPasteTarget;"
                            + "if(!t||t.id!==" + JSONObject.quote(target) + "||!t.element.isConnected)return;"
                            + "var s=atob(" + JSONObject.quote(encoded) + "),a=new Uint8Array(s.length);"
                            + "for(var i=0;i<s.length;i++)a[i]=s.charCodeAt(i);"
                            + "var f=new File([a],'clipboard-image',{type:" + JSONObject.quote(mime) + "}),d=new DataTransfer();d.items.add(f);"
                            + "var e=t.element;if(e.tagName==='INPUT'&&e.type==='file'){e.files=d.files;e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));}"
                            + "else if(e.dispatchEvent(new ClipboardEvent('paste',{clipboardData:d,bubbles:true,cancelable:true}))&&e.isContentEditable){e.focus();document.execCommand('insertImage',false,'data:'+f.type+';base64,'+"
                            + JSONObject.quote(encoded) + ");}})()", null);
                });
            } catch (Exception e) {
                activity.runOnUiThread(() -> message("Gambar tidak dapat ditempel."));
            }
        }, "paste-image").start();
    }

    void close() {
        closed = true;
        if (dialog != null) dialog.dismiss();
        dialog = null;
        cameraAction = null;
        if (cameraRequest != null) cameraRequest.deny();
        cameraRequest = null;
        clearCamera(true);
        finishFile(null);
    }

    public static class MediaProvider extends MainActivity.ShareProvider {
        @Override
        File fileFor(Uri uri) {
            String name = uri.getLastPathSegment();
            if (getContext() == null || name == null || !name.matches("image-[a-zA-Z0-9_-]+\\.[a-zA-Z0-9]+")) return null;
            File file = new File(new File(getContext().getCacheDir(), "web-media"), name);
            return file.isFile() ? file : null;
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            File file = fileFor(uri);
            if (file == null) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
        }
    }
}
