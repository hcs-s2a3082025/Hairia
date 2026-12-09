package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.exception.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anthropic Messages API のクライアント。
 * 写真から観察文を作る（画像入力）・分析結果を構造化JSONで受け取る（ツール呼び出し）の2つを提供する。
 * APIキーは環境変数 ANTHROPIC_API_KEY から読み込み、ログには出力しない。
 */
@Component
public class AiClient {
    private static final Logger LOG = LoggerFactory.getLogger(AiClient.class);
    private static final String TOOL = "report_hair_analysis";
    private static final String COLOR_TOOL = "report_color_analysis";
    private static final Pattern DATA_URI = Pattern.compile("^data:(image/(?:jpeg|png|gif|webp));base64,([A-Za-z0-9+/=]+)$");

    private static final String PHOTO_SYSTEM = """
            あなたは美容室の美容師を支援するアシスタントです。
            髪の毛の写真から、見た目で判断できる髪の状態を、日本語の文章（200〜400字）で説明してください。
            ツヤ、うねり・くせの出方、毛先の広がり、枝毛・切れ毛の有無、パサつき、色ムラ・退色、根元と毛先の色の違い、毛量や太さの印象などを述べます。
            写真から分からない点は断定せず、「写真からは判断できません」と書いてください。
            診断や施術の推奨はせず、見たままの観察に留めてください。人物の特定や顔の特徴には触れないでください。
            写真が髪の毛でない場合は、その旨だけを述べてください。
            """;

    private static final String ANALYSIS_SYSTEM = """
            あなたは美容室のカウンセリングを支援するヘアアナリストです。
            美容師が入力した情報から、髪の状態をランク付けし、ヘアカラーに関する分析を report_hair_analysis で報告します。
            方針:
            - 結果は美容師の判断を補助する参考情報です。施術の安全性を保証せず、最終判断は美容師が行います。
            - 写真や入力だけでは分からない点（髪内部の状態、触感、薬剤の残留など）は断定せず、uncertainty に「触診・毛束テストで確認すべき点」として挙げます。
            - ブリーチの回数は、髪を健康に保てる範囲で保守的に見積もります。ダメージが4以上、ブリーチ履歴が多い・最近である、縮毛矯正やパーマの履歴が重なる場合は少なく見積もります。
            - ランク: A=健康（ダメージが小さい）、B=良好、C=注意（ダメージが出始めている）、D=要ケア（施術は慎重に）、E=強いダメージ（高負荷な施術は避ける）。rankLabel はそれぞれ「健康」「良好」「注意が必要」「要ケア」「強いダメージ」です。
            - score は0〜100の髪の健康度（高いほど良い）です。
            - colors には、実現可能性を判断した髪色を4〜6件、実現しやすいものから挙げます。level は easy（実現しやすい）/ conditional（条件付き）/ hard（現状では難しい）。ブリーチが必要かを needsBleach に示し、reason に理由を書きます。
            - roadmap は3〜4工程で、w=時期、t=内容、e=期待される変化、n=注意です。
            - 日本語で、専門用語を使いすぎず、お客様にも説明できる表現にします。
            """;

    private static final String SCHEMA = """
            {"type":"object","properties":{
             "rank":{"type":"string","enum":["A","B","C","D","E"]},
             "rankLabel":{"type":"string"},
             "score":{"type":"integer","minimum":0,"maximum":100},
             "summary":{"type":"string","description":"髪の状態の要約（200字程度）"},
             "explanation":{"type":"string","description":"ランクの理由と髪の状態の説明"},
             "bleach":{"type":"object","properties":{"maxTimes":{"type":"integer","minimum":0,"maximum":4},"intervalWeeks":{"type":"integer","minimum":0,"maximum":12},"note":{"type":"string"}},"required":["maxTimes","intervalWeeks","note"]},
             "colors":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"level":{"type":"string","enum":["easy","conditional","hard"]},"needsBleach":{"type":"boolean"},"reason":{"type":"string"}},"required":["name","level","needsBleach","reason"]}},
             "care":{"type":"array","items":{"type":"string"}},
             "cautions":{"type":"array","items":{"type":"string"}},
             "uncertainty":{"type":"array","items":{"type":"string"}},
             "roadmap":{"type":"array","items":{"type":"object","properties":{"w":{"type":"string"},"t":{"type":"string"},"e":{"type":"string"},"n":{"type":"string"}},"required":["w","t","e","n"]}}
            },"required":["rank","rankLabel","score","summary","explanation","bleach","colors","care","cautions","uncertainty","roadmap"]}
            """;

    private static final String COLOR_SYSTEM = """
            あなたは美容室のカウンセリングを支援するヘアカラーアナリストです。
            美容師が入力した希望色・現在の髪色・髪質・施術履歴から、希望のカラーが実現できる可能かを分析し、
            report_color_analysis で構造化した結果を報告します。
            結果は美容師の判断を補助する参考情報であり、施術の安全性を保証せず、最終判断は美容師が行います。
            ブリーチ回数は保守的に見積もり、ダメージ、最近のブリーチ、縮毛矯正・パーマの履歴を考慮します。
            feasibility は A/B/C とし、A は実現しやすい、B は条件付き、C は段階的な施術が必要です。
            日本語で、お客様にも説明できる表現にします。
            """;

    private static final String COLOR_SCHEMA = """
            {"type":"object","properties":{
             "feasibility":{"type":"string","enum":["A","B","C"]},
             "summary":{"type":"string"},
             "explanation":{"type":"string"},
             "bleachTimes":{"type":"integer","minimum":0,"maximum":4},
             "sessions":{"type":"integer","minimum":1,"maximum":6},
             "totalWeeks":{"type":"integer","minimum":0,"maximum":52},
             "expectedHex":{"type":"string","pattern":"^#[0-9a-fA-F]{6}$"},
             "expectedTone":{"type":"string"},
             "damageImpact":{"type":"object","properties":{
              "level":{"type":"string","enum":["low","medium","high"]},"note":{"type":"string"}
             }},"maintenance":{"type":"string"},
             "process":{"type":"array","items":{"type":"object","properties":{
              "title":{"type":"string"},"detail":{"type":"string"},"afterWeeks":{"type":"integer","minimum":0,"maximum":26}
             },"required":["title","detail","afterWeeks"]}},
             "alternatives":{"type":"array","items":{"type":"object","properties":{
              "name":{"type":"string"},"hex":{"type":"string","pattern":"^#[0-9a-fA-F]{6}$"},"reason":{"type":"string"}
             },"required":["name","hex","reason"]}},
             "cautions":{"type":"array","items":{"type":"string"}},
             "care":{"type":"array","items":{"type":"string"}},
             "uncertainty":{"type":"array","items":{"type":"string"}},
             "roadmap":{"type":"array","items":{"type":"object","properties":{
              "w":{"type":"string"},"t":{"type":"string"},"e":{"type":"string"},"n":{"type":"string"}
             },"required":["w","t","e","n"]}}
            },"required":["feasibility","summary","explanation","bleachTimes","sessions","totalWeeks","expectedHex","expectedTone","damageImpact","maintenance","process","alternatives","cautions","care","uncertainty","roadmap"]}
            """;

    private final ObjectMapper om;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String apiKey;
    private final String model;
    private final String baseUrl;

    public AiClient(ObjectMapper om,
                    @Value("${hairia.ai.api-key:}") String apiKey,
                    @Value("${hairia.ai.model:claude-sonnet-5-5}") String model,
                    @Value("${hairia.ai.base-url:https://api.anthropic.com}") String baseUrl) {
        this.om = om;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    public boolean enabled() {
        return !apiKey.isEmpty();
    }

    public String model() {
        return model;
    }

    /** 髪の毛の写真（data URI）から、見た目の観察文を作る。 */
    public String describePhoto(String dataUri) {
        Matcher m = DATA_URI.matcher(dataUri == null ? "" : dataUri);
        if (!m.matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "写真の形式が正しくありません");
        }
        Map<String, Object> image = Map.of("type", "image",
                "source", Map.of("type", "base64", "media_type", m.group(1), "data", m.group(2)));
        Map<String, Object> text = Map.of("type", "text", "text", "この髪の毛の写真を観察してください。");
        Map<String, Object> msg = Map.of("role", "user", "content", List.of(image, text));
        JsonNode res = call(Map.of("model", model, "max_tokens", 700, "system", PHOTO_SYSTEM, "messages", List.of(msg)));
        StringBuilder sb = new StringBuilder();
        for (JsonNode block : res.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                sb.append(block.path("text").asText());
            }
        }
        String out = sb.toString().trim();
        if (out.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AIから結果を取得できませんでした");
        }
        return out;
    }

    /** 入力情報から、構造化された分析結果（JSON）を受け取る。 */
    public Map<String, Object> analyze(String userText) {
        try {
            Map<String, Object> msg = Map.of("role", "user", "content", userText);
            Map<String, Object> tool = Map.of("name", TOOL, "description", "髪の状態の分析結果を報告する", "input_schema", om.readTree(SCHEMA));
            JsonNode res = call(Map.of("model", model, "max_tokens", 2500, "system", ANALYSIS_SYSTEM, "messages", List.of(msg),
                    "tools", List.of(tool), "tool_choice", Map.of("type", "tool", "name", TOOL)));
            for (JsonNode block : res.path("content")) {
                if ("tool_use".equals(block.path("type").asText())) {
                    return om.convertValue(block.path("input"), new TypeReference<Map<String, Object>>() {
                    });
                }
            }
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AIの分析結果を解釈できませんでした");
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "AIの分析結果を解釈できませんでした");
    }

    /** カラー施術の実現可能性を構造化した分析結果として受け取る。 */
    public Map<String, Object> analyzeColor(String userText) {
        try {
            Map<String, Object> msg = Map.of("role", "user", "content", userText);
            Map<String, Object> tool = Map.of("name", COLOR_TOOL, "description", "希望カラーの実現可能性と施術計画を報告する", "input_schema", om.readTree(COLOR_SCHEMA));
            JsonNode res = call(Map.of("model", model, "max_tokens", 3000, "system", COLOR_SYSTEM, "messages", List.of(msg),
                    "tools", List.of(tool), "tool_choice", Map.of("type", "tool", "name", COLOR_TOOL)));
            for (JsonNode block : res.path("content")) {
                if ("tool_use".equals(block.path("type").asText())) {
                    return om.convertValue(block.path("input"), new TypeReference<Map<String, Object>>() {
                    });
                }
            }
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AIのカラー分析結果を解釈できませんでした");
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "AIのカラー分析結果を解釈できませんでした");
    }

    private JsonNode call(Map<String, Object> body) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI機能が未設定です（環境変数 ANTHROPIC_API_KEY を設定してください）");
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/v1/messages"))
                    .timeout(Duration.ofSeconds(90))
                    .header("content-type", "application/json")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body)))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                LOG.warn("AI API エラー: HTTP {}", res.statusCode());
                throw new ApiException(HttpStatus.BAD_GATEWAY, "AIサービスでエラーが発生しました（" + res.statusCode() + "）");
            }
            return om.readTree(res.body());
        } catch (ApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AIサービスへの接続が中断されました");
        } catch (IOException | RuntimeException e) {
            LOG.warn("AI API 通信エラー: {}", e.toString());
            throw new ApiException(HttpStatus.BAD_GATEWAY, "AIサービスに接続できませんでした。時間をおいて再度お試しください");
        }
    }
}
