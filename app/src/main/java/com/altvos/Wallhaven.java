package com.altvos;

import java.io.*;
import java.net.*;
import java.util.ArrayList;
import java.util.Random;
import org.json.*;

final class Wallhaven {
    private static void download(String address, OutputStream out, int limit) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        Tls.apply(c);
        c.setConnectTimeout(5000);
        c.setReadTimeout(8000);
        c.setInstanceFollowRedirects(false);
        try {
            // getContentLengthLong() is API 24; parse the header for API 23.
            String header = c.getHeaderField("Content-Length");
            long length = -1;
            if (header != null) {
                try { length = Long.parseLong(header.trim()); } catch (NumberFormatException ignored) { }
            }
            if (c.getResponseCode() != 200 || length > limit) throw new IOException();
            try (InputStream in = c.getInputStream()) {
                byte[] buffer = new byte[16384];
                for (int n; (n = in.read(buffer)) != -1;) {
                    limit -= n;
                    if (limit < 0 || Thread.currentThread().isInterrupted()) throw new IOException();
                    out.write(buffer, 0, n);
                }
            }
        } finally { c.disconnect(); }
    }

    static String fetch(File file, int category, int width, String last) throws IOException, JSONException {
        ByteArrayOutputStream json = new ByteArrayOutputStream();
        download(WallpaperPolicy.search(category, width), json, 256 * 1024);
        JSONArray items = new JSONObject(json.toString("UTF-8")).getJSONArray("data");
        ArrayList<String> choices = new ArrayList<>();
        int limit = 12 * 1024 * 1024;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            String path = item.optString("path");
            if ("sfw".equals(item.optString("purity")) && item.optLong("file_size") <= limit
                    && path.startsWith("https://w.wallhaven.cc/full/") && !path.equals(last))
                choices.add(path);
        }
        if (choices.isEmpty()) throw new IOException();
        String path = choices.get(new Random().nextInt(choices.size()));
        try (FileOutputStream out = new FileOutputStream(file)) {
            download(path, out, limit);
        }
        return path;
    }
}
