import java.awt.AWTEvent;
import java.awt.Toolkit;
import java.awt.event.WindowEvent;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.net.URLStreamHandler;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Browser demo entry point. Answers every `http://` request from memory, then starts the unmodified client.
 * Response shapes mirror `backend/apis/`. All people and posts are fictional.
 */
public class DemoMain {
    private static final String IMAGE_HOST = "demo.test";
    private static final String AI_URL = "https://natewbrooks.com/api/memorial";
    private static final String[] IMAGES = { "candle.png", "star.png", "sunrise.png" };
    private static final String[] TEMPLATES = {
        "Today we remember %1$s, who passed on %2$s. Known to family and friends for quiet leadership and steady "
            + "kindness, they served with dedication and always put others first. May we carry that example forward "
            + "and honor a legacy of service and sacrifice.",
        "On %2$s, we lost %1$s. Teammates remember a calm voice, a generous spirit, and an unwavering commitment to "
            + "the people beside them. May we never forget their service, and may their memory bring comfort to all "
            + "who knew them."
    };
    private static final String TEMPLATE_FOOTER =
        "\n\n[Demo text from a canned template. No AI model was used.]\n\n#DIMFRemembers #DemoPost";

    private static final Map<String, JSONObject> users = new TreeMap<>();
    private static final Map<Integer, JSONObject> posts = new TreeMap<>();
    private static final List<String> imageUrls = new ArrayList<>();
    private static final JSONArray platforms = new JSONArray();
    private static int nextPostId = 1;
    private static int generatedCount = 0;

    public static void main(String[] args) {
        seed();
        URL.setURLStreamHandlerFactory(protocol -> !"http".equals(protocol) ? null : new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new DemoConnection(url);
            }
        });
        showNoticeOnOpen();
        Main.main(args);
    }

    /**
     * Shows the demo notice over the main window.
     * It must stay modal: closing it is what moves keyboard focus off the closed login dialog in CheerpJ.
     */
    private static void showNoticeOnOpen() {
        Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
            if (event.getID() == WindowEvent.WINDOW_OPENED && event.getSource() instanceof JFrame) {
                SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog((JFrame) event.getSource(),
                    "This demo uses fictional people and sample posts.\nNothing is saved or shared.",
                    "Demo", JOptionPane.INFORMATION_MESSAGE));
            }
        }, AWTEvent.WINDOW_EVENT_MASK);
    }

    private static void seed() {
        addUser("user", "", "pass");
        // Blank `PlatformURL` keeps the client from opening real share pages with fictional memorials.
        for (String name : new String[] { "LinkedIn", "Instagram", "Facebook", "X" }) {
            platforms.put(new JSONObject()
                .put("PlatformID", platforms.length() + 1)
                .put("Name", name)
                .put("APIAccessStatus", 0)
                .put("PlatformURL", "")
                .put("IconURL", "/resources/images/" + name.toLowerCase(Locale.ROOT) + ".png"));
        }
        seedPost("SGT Example Alpha (Fictional)", "2099-01-01", "candle.png", 1, 3);
        seedPost("CPL Placeholder Bravo (Fictional)", "2099-02-02", "star.png", 4);
        seedPost("SPC Sample Charlie (Fictional)", "2099-03-03", "sunrise.png", 2, 3);
    }

    private static void seedPost(String name, String date, String image, Integer... platformIds) {
        savePost(nextPostId++, new JSONObject()
            .put("name", name)
            .put("date_of_death", date)
            .put("content", generate(name + " " + date))
            .put("created_by", 1)
            .put("creator_username", "user")
            .put("platforms", new JSONArray(platformIds))
            .put("images", new JSONArray().put(imageUrl(image))));
    }

    private static String imageUrl(String file) {
        return "http://" + IMAGE_HOST + "/" + file;
    }

    private static JSONObject addUser(String username, String email, String password) {
        JSONObject user = new JSONObject()
            .put("UserID", users.size() + 1)
            .put("Username", username)
            .put("Email", email)
            .put("Password", password);
        users.put(username, user);
        return user;
    }

    private static void savePost(int id, JSONObject body) {
        JSONArray images = new JSONArray();
        for (Object url : body.getJSONArray("images")) {
            if (!imageUrls.contains(url)) {
                imageUrls.add((String) url);
            }
            images.put(new JSONObject()
                .put("ImageID", imageUrls.indexOf(url) + 1)
                .put("URL", url)
                .put("Source", "Demo"));
        }
        posts.put(id, new JSONObject()
            .put("PostID", id)
            .put("Name", body.getString("name"))
            .put("DateOfDeath", body.getString("date_of_death"))
            .put("Content", body.getString("content"))
            .put("CreatedBy", body.optInt("created_by"))
            .put("CreatorUsername", body.optString("creator_username"))
            .put("images", images)
            .put("platforms", selectPlatforms(body.getJSONArray("platforms"))));
    }

    private static JSONArray selectPlatforms(JSONArray ids) {
        JSONArray selected = new JSONArray();
        for (int i = 0; i < ids.length(); i++) {
            selected.put(platforms.get(ids.getInt(i) - 1));
        }
        return selected;
    }

    /** `query` is the client's "name yyyy-MM-dd" search string. */
    private static String generate(String query) {
        int split = query.lastIndexOf(' ');
        String date = LocalDate.parse(query.substring(split + 1))
            .format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US));
        return String.format(TEMPLATES[generatedCount++ % TEMPLATES.length], query.substring(0, split), date)
            + TEMPLATE_FOOTER;
    }

    /** Asks the portfolio server for an AI memorial. Falls back to a template if it is unavailable. */
    private static String writeMemorial(String query) {
        int split = query.lastIndexOf(' ');
        try {
            HttpURLConnection connection = (HttpURLConnection) new URL(AI_URL).openConnection();
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(new JSONObject()
                    .put("name", query.substring(0, split))
                    .put("date", query.substring(split + 1))
                    .toString().getBytes("UTF-8"));
            }
            try (InputStream in = connection.getInputStream()) {
                return new JSONObject(new String(in.readAllBytes(), "UTF-8")).getString("content")
                    + "\n\n[Written by AI for this demo. Details may be wrong.]";
            }
        } catch (IOException | RuntimeException e) {
            System.out.println("AI unavailable, using a template: " + e);
            return generate(query);
        }
    }

    private static class DemoConnection extends HttpURLConnection {
        private final ByteArrayOutputStream request = new ByteArrayOutputStream();
        private byte[] response;

        DemoConnection(URL url) {
            super(url);
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public OutputStream getOutputStream() {
            return request;
        }

        @Override
        public int getResponseCode() throws IOException {
            if (response == null && url.getPath().startsWith("/api/ai")) {
                // Outside the lock, so a slow AI reply does not freeze the app.
                responseCode = 200;
                response = new JSONObject().put("response", writeMemorial(body().getString("q")))
                    .toString().getBytes("UTF-8");
            }
            if (response == null) {
                synchronized (DemoMain.class) {
                    responseCode = 200;
                    response = IMAGE_HOST.equals(url.getHost()) ? readImage() : route().getBytes("UTF-8");
                }
            }
            return responseCode;
        }

        @Override
        public InputStream getInputStream() throws IOException {
            if (getResponseCode() >= 400) {
                throw new IOException("HTTP " + responseCode + " for " + url);
            }
            return new ByteArrayInputStream(response);
        }

        @Override
        public InputStream getErrorStream() {
            return new ByteArrayInputStream(response);
        }

        private byte[] readImage() throws IOException {
            try (InputStream in = DemoMain.class.getResourceAsStream("/demo-images" + url.getPath())) {
                if (in == null) {
                    throw new FileNotFoundException(url.toString());
                }
                return in.readAllBytes();
            }
        }

        private String error(int code, String detail) {
            responseCode = code;
            return new JSONObject().put("detail", detail).toString();
        }

        private JSONObject body() throws IOException {
            return new JSONObject(request.toString("UTF-8"));
        }

        private String route() throws IOException {
            String path = url.getPath().replaceFirst("^/api/", "").replaceFirst("/$", "");
            String route = method + " " + path.replaceFirst("\\d+", "{id}");
            switch (route) {
                case "POST auth/login": {
                    JSONObject user = users.get(body().getString("username"));
                    return user != null && user.getString("Password").equals(body().getString("password"))
                        ? session(user)
                        : error(401, "Invalid credentials");
                }
                case "POST auth/register":
                    return users.containsKey(body().getString("username"))
                        ? error(400, "User with this username already exists")
                        : session(addUser(body().getString("username"), body().getString("email"),
                            body().getString("password")));
                case "GET platforms":
                    return platforms.toString();
                case "GET posts":
                    return new JSONArray(posts.values()).toString();
                case "POST posts":
                    savePost(nextPostId, body());
                    return new JSONObject().put("post_id", nextPostId++).toString();
                case "GET google/search":
                    // The client splits this string by hand, so key order and spacing matter.
                    return "{\"q\":" + JSONObject.quote(query()) + ",\"summary\":\"Demo search result\"}";
                case "GET google/images": {
                    JSONArray thumbnails = new JSONArray();
                    for (String image : IMAGES) {
                        thumbnails.put(imageUrl(image));
                    }
                    return new JSONObject().put("thumbnails", thumbnails).toString();
                }
                case "GET export/excel":
                    responseCode = 501;
                    return "Excel export is not available in the demo.";
                case "DELETE posts/images": {
                    JSONArray images = posts.get(body().getInt("post_id")).getJSONArray("images");
                    for (int i = images.length() - 1; i >= 0; i--) {
                        if (images.getJSONObject(i).getInt("ImageID") == body().getInt("image_id")) {
                            images.remove(i);
                        }
                    }
                    return new JSONObject().put("status", "Image unlinked from post").toString();
                }
            }

            String[] parts = path.split("/");
            int id = route.contains("{id}") ? Integer.parseInt(parts[1]) : -1;
            if (!posts.containsKey(id)) {
                return error(404, "Not available in the demo");
            }
            switch (route) {
                case "PUT posts/{id}":
                    savePost(id, body());
                    return new JSONObject().put("post_id", id).toString();
                case "DELETE posts/{id}":
                    posts.remove(id);
                    return "{}";
                case "GET posts/{id}/images":
                case "GET posts/{id}/platforms":
                    return posts.get(id).getJSONArray(parts[2]).toString();
                case "PUT posts/{id}/platforms":
                    posts.get(id).put("platforms", selectPlatforms(body().getJSONArray("platform_ids")));
                    return "{}";
                default:
                    return error(404, "Not available in the demo");
            }
        }

        private String query() throws IOException {
            return URLDecoder.decode(url.getQuery().substring("q=".length()), "UTF-8");
        }

        private static String session(JSONObject user) {
            return new JSONObject()
                .put("token", "demo-token-" + user.getInt("UserID"))
                .put("user", new JSONObject(user, "UserID", "Username", "Email"))
                .toString();
        }
    }
}
