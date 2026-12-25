package com.tescophil.gummyfin;

import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Checks a typed address really is a Jellyfin server, and finds servers on the local network. */
final class ServerFinder {
    private static final String INFO_PATH = "/System/Info/Public";

    static final class Server {
        final String base;
        final String name;

        Server(String base, String name) {
            this.base = base;
            this.name = name;
        }
    }

    interface Found {
        void onFound(Server server);
    }

    private ServerFinder() { }

    /** Tries the address as typed, then with the usual scheme and port filled in. Blocking. */
    static Server check(String typed) throws IOException {
        IOException first = null;
        for (String base : candidates(typed)) {
            try {
                return probe(base, 5000);
            } catch (IOException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        throw first != null ? first : new IOException("Enter an address");
    }

    static List<String> candidates(String typed) {
        List<String> out = new ArrayList<String>();
        String s = typed.trim().replaceAll("\\s+", "");
        int web = s.indexOf("/web");
        if (web > 0 && (web + 4 == s.length() || "/#?".indexOf(s.charAt(web + 4)) >= 0)) {
            s = s.substring(0, web);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.isEmpty()) {
            return out;
        }
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            out.add(s);
            return out;
        }
        int slash = s.indexOf('/');
        String host = slash < 0 ? s : s.substring(0, slash);
        String path = slash < 0 ? "" : s.substring(slash);
        if (host.matches(".*:\\d+$")) {
            out.add("http://" + s);
            out.add("https://" + s);
        } else {
            out.add("http://" + host + ":8096" + path);
            out.add("https://" + s);
            out.add("http://" + s);
        }
        return out;
    }

    private static Server probe(String base, int timeout) throws IOException {
        String url = base + INFO_PATH;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            try {
                c.setConnectTimeout(timeout);
                c.setReadTimeout(timeout);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                    continue;
                }
                if (code == 503) {
                    throw new IOException("Jellyfin is still starting up");
                }
                if (code != 200) {
                    throw new IOException("The server answered with error " + code);
                }
                JSONObject json;
                try {
                    json = new JSONObject(new String(readAll(c.getInputStream()), "UTF-8"));
                } catch (org.json.JSONException e) {
                    throw new IOException("That address isn't a Jellyfin server");
                }
                if (!json.has("Id") || !json.has("Version")) {
                    throw new IOException("That address isn't a Jellyfin server");
                }
                // A redirect may have changed the scheme, host or base path
                String finalBase = url.endsWith(INFO_PATH) ? url.substring(0, url.length() - INFO_PATH.length()) : base;
                return new Server(finalBase, json.optString("ServerName", "Jellyfin"));
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    /** Sends Jellyfin's discovery broadcast and reports each server that can be reached. Blocking, about 4 seconds. */
    static void discover(Found found) {
        Set<String> seen = new HashSet<String>();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            byte[] ask = "Who is JellyfinServer?".getBytes("UTF-8");
            InetAddress all = InetAddress.getByName("255.255.255.255");
            for (int round = 0; round < 2; round++) {
                socket.send(new DatagramPacket(ask, ask.length, all, 7359));
                long end = System.currentTimeMillis() + 2000;
                while (true) {
                    int left = (int) (end - System.currentTimeMillis());
                    if (left <= 0) {
                        break;
                    }
                    socket.setSoTimeout(left);
                    DatagramPacket reply = new DatagramPacket(new byte[4096], 4096);
                    try {
                        socket.receive(reply);
                    } catch (SocketTimeoutException e) {
                        break;
                    }
                    try {
                        JSONObject json = new JSONObject(new String(reply.getData(), 0, reply.getLength(), "UTF-8"));
                        if (!seen.add(json.optString("Id"))) {
                            continue;
                        }
                        Server server = reachable(json.optString("Address"), reply.getAddress().getHostAddress());
                        if (server != null) {
                            found.onFound(server);
                        }
                    } catch (org.json.JSONException e) {
                        // not a Jellyfin reply
                    }
                }
            }
        } catch (IOException e) {
            // no network, or broadcasts blocked: the address can still be typed
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    /** In Docker the advertised address can be one only the container knows, so fall back to where the reply came from. */
    private static Server reachable(String advertised, String sender) {
        List<String> tries = new ArrayList<String>();
        if (advertised != null && advertised.startsWith("http")) {
            tries.add(advertised.replaceAll("/+$", ""));
            int port = Uri.parse(advertised).getPort();
            if (port > 0) {
                tries.add("http://" + sender + ":" + port);
            }
        }
        tries.add("http://" + sender + ":8096");
        for (String base : tries) {
            try {
                return probe(base, 1500);
            } catch (IOException e) {
                // try the next
            }
        }
        return null;
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
