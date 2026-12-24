import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

/**
 * Weekly YouTube health check: runs the same NewPipeExtractor jars the app ships with (app/libs) to search
 * YouTube, open a video and fetch the first bytes of its audio. Exit code 0 = YouTube works in the app,
 * anything else = playback or search in the app is probably broken and NewPipeExtractor needs an update.
 */
public class YoutubeCheck {
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0";
    static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build();

    static class Dl extends Downloader {
        @Override public Response execute(Request r) throws java.io.IOException, ReCaptchaException {
            byte[] data = r.dataToSend();
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(r.url())).timeout(Duration.ofSeconds(30))
                    .method(r.httpMethod(), data == null ? HttpRequest.BodyPublishers.noBody()
                            : HttpRequest.BodyPublishers.ofByteArray(data));
            b.setHeader("User-Agent", UA);
            for (Map.Entry<String, List<String>> e : r.headers().entrySet()) {
                String k = e.getKey();
                if (k.equalsIgnoreCase("host") || k.equalsIgnoreCase("content-length") || k.equalsIgnoreCase("connection")) continue;
                for (String v : e.getValue()) b.header(k, v);
            }
            try {
                HttpResponse<String> resp = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 429) throw new ReCaptchaException("reCaptcha Challenge requested", r.url());
                return new Response(resp.statusCode(), "", resp.headers().map(), resp.body(), resp.uri().toString());
            } catch (InterruptedException e) {
                throw new java.io.IOException(e);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        NewPipe.init(new Dl());
        var yt = ServiceList.YouTube;
        SearchInfo search = SearchInfo.getInfo(yt, yt.getSearchQHFactory().fromQuery("مسلسل", List.of("videos"), ""));
        String url = null;
        for (InfoItem it : search.getRelatedItems()) {
            if (it instanceof StreamInfoItem) { url = it.getUrl(); break; }
        }
        if (url == null) throw new IllegalStateException("search returned no videos");
        System.out.println("search ok: " + search.getRelatedItems().size() + " items, opening " + url);

        // Search filters (app/src/.../data/FilteredSearch.java): newest first, uploaded in the last month.
        var newsQuery = yt.getSearchQHFactory().fromQuery("news", List.of("videos"), "");
        SearchInfo recent = com.wetube.app.data.FilteredSearch.search(yt, newsQuery,
                com.wetube.app.data.FilteredSearch.params(com.wetube.app.data.FilteredSearch.SORT_DATE,
                        com.wetube.app.data.FilteredSearch.DATE_MONTH, 0));
        long monthAgo = System.currentTimeMillis() - 40L * 24 * 3600 * 1000, dated = 0, old = 0;
        for (InfoItem it : recent.getRelatedItems()) {
            if (!(it instanceof StreamInfoItem)) continue;
            var d = ((StreamInfoItem) it).getUploadDate();
            if (d == null) continue;
            dated++;
            if (d.offsetDateTime().toInstant().toEpochMilli() < monthAgo) old++;
        }
        System.out.println("filtered search: " + recent.getRelatedItems().size() + " items, " + dated + " dated, "
                + old + " older than a month, next page " + (recent.getNextPage() != null));
        if (dated == 0 || old > dated / 5) throw new IllegalStateException("search filters (newest, last month) don't work");
        if (recent.getNextPage() != null && SearchInfo.getMoreItems(yt, newsQuery, recent.getNextPage()).getItems().isEmpty())
            throw new IllegalStateException("filtered search has no second page");

        StreamInfo info;
        try {
            info = StreamInfo.getInfo(yt, url);
        } catch (SignInConfirmNotBotException e) {
            // GitHub's servers are datacenter IPs, which YouTube often asks to "sign in to confirm you're not a
            // bot". That says nothing about home connections like the user's, so it is not counted as broken.
            System.out.println("WATCH BLOCKED FOR THIS IP (inconclusive): " + e.getMessage());
            System.exit(3);
            return;
        }
        List<AudioStream> audio = info.getAudioStreams();
        System.out.println("video ok: '" + info.getName() + "', " + audio.size() + " audio / "
                + info.getVideoOnlyStreams().size() + " video-only streams");
        if (audio.isEmpty()) throw new IllegalStateException("no audio streams");

        // Same request shape the app's player uses (range= param, POST with rn=), see net/Http.kt.
        String s = audio.get(0).getContent();
        String probe = s + (s.contains("?") ? "&" : "?") + "range=0-9999&rn=1";
        HttpRequest.Builder pb = HttpRequest.newBuilder(URI.create(probe)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", YoutubeParsingHelper.isVisionOsStreamingUrl(s)
                        ? YoutubeParsingHelper.getVisionOsUserAgent(null) : UA)
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[]{0x78, 0}));
        if (YoutubeParsingHelper.isWebStreamingUrl(s)) {
            pb.header("Origin", "https://www.youtube.com").header("Referer", "https://www.youtube.com/");
        }
        HttpResponse<byte[]> r = HTTP.send(pb.build(), HttpResponse.BodyHandlers.ofByteArray());
        System.out.println("stream fetch: HTTP " + r.statusCode() + ", " + r.body().length + " bytes");
        if (r.statusCode() / 100 != 2 || r.body().length < 1000) throw new IllegalStateException("stream not downloadable");
        System.out.println("YOUTUBE OK");
    }
}
