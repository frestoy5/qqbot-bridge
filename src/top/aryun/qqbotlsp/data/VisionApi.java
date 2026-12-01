package top.aryun.qqbotlsp.data;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** OpenAI 兼容的视觉接口客户端；不绑定具体厂商。 */
public final class VisionApi {

    private VisionApi() {
    }

    public static String recognize(byte[] jpeg, Prefs prefs) throws Exception {
        String base = prefs.visionBaseUrl().trim();
        String key = prefs.visionKey().trim();
        String model = prefs.visionModel().trim();
        String prompt = prefs.visionPrompt().trim();
        if (base.isEmpty() || key.isEmpty() || model.isEmpty()) {
            throw new IllegalStateException("还没配置视觉接口（Base URL / API Key / 模型）");
        }
        if (prompt.isEmpty()) {
            prompt = "请描述这张图片的内容，并提取其中的文字。";
        }
        String endpoint = base.endsWith("/chat/completions")
                ? base : base.replaceAll("/+$", "") + "/chat/completions";

        JSONObject image = new JSONObject();
        image.put("url", "data:image/jpeg;base64,"
                + Base64.encodeToString(jpeg, Base64.NO_WRAP));
        JSONObject imagePart = new JSONObject();
        imagePart.put("type", "image_url");
        imagePart.put("image_url", image);
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", prompt);
        JSONArray content = new JSONArray();
        content.put(textPart);
        content.put(imagePart);

        JSONObject message = new JSONObject();
        message.put("role", "user");
        message.put("content", content);
        JSONArray messages = new JSONArray();
        messages.put(message);

        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        body.put("max_tokens", 800);

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(90000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setDoOutput(true);
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream out = conn.getOutputStream();
            out.write(bytes);
            out.close();

            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String raw = readAll(stream);
            JSONObject json = raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
            if (status < 200 || status >= 300 || json.has("error")) {
                String errorText = "HTTP " + status;
                JSONObject error = json.optJSONObject("error");
                if (error != null) {
                    errorText += " · " + error.optString("message", "接口错误");
                }
                throw new IllegalStateException(errorText);
            }
            JSONArray choices = json.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new IllegalStateException("视觉接口没有返回 choices");
            }
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) {
                throw new IllegalStateException("视觉接口没有返回 message");
            }
            Object value = msg.opt("content");
            if (value instanceof String) {
                return ((String) value).trim();
            }
            if (value instanceof JSONArray) {
                StringBuilder text = new StringBuilder();
                JSONArray parts = (JSONArray) value;
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.optJSONObject(i);
                    if (part != null && part.optString("type").equals("text")) {
                        text.append(part.optString("text"));
                    }
                }
                return text.toString().trim();
            }
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream,
                StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            out.append(line);
            if (out.length() > 1024 * 1024) {
                break;
            }
        }
        reader.close();
        return out.toString();
    }
}
