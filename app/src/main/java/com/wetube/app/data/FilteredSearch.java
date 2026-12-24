package com.wetube.app.data;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonWriter;

import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper;
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeSearchExtractor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * YouTube search with YouTube's own "Filters" (sort by upload date or views, upload date, length).
 * NewPipeExtractor only sends a fixed filter per content type, so this extractor sends the same search
 * request with our own filter parameter. Only the first page needs it: the next-page token YouTube sends
 * back already carries the filters, so {@link SearchInfo#getMoreItems} keeps working as before.
 * Written in Java so the weekly YouTube check (.github/youtube-check) runs this same file.
 */
public final class FilteredSearch {
    private FilteredSearch() { }

    public static final int SORT_RELEVANCE = 0, SORT_DATE = 2, SORT_VIEWS = 3;
    public static final int DATE_ANY = 0, DATE_HOUR = 1, DATE_TODAY = 2, DATE_WEEK = 3, DATE_MONTH = 4, DATE_YEAR = 5;
    public static final int LENGTH_ANY = 0, LENGTH_SHORT = 1, LENGTH_LONG = 2, LENGTH_MEDIUM = 3;

    /**
     * YouTube's search "sp" parameter: a small protobuf message, base64 and URL encoded.
     * Field 1 = sort; field 2 = filters (1 upload date, 2 type: 1 = videos, 3 length); field 30 = 1 as NewPipe sends.
     * Short = under 4 minutes, medium = 4 to 20, long = over 20.
     */
    public static String params(int sort, int date, int length) {
        ByteArrayOutputStream filters = new ByteArrayOutputStream();
        if (date > 0) { filters.write(0x08); filters.write(date); }
        filters.write(0x10); filters.write(1);
        if (length > 0) { filters.write(0x18); filters.write(length); }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (sort > 0) { out.write(0x08); out.write(sort); }
        byte[] f = filters.toByteArray();
        out.write(0x12); out.write(f.length); out.write(f, 0, f.length);
        out.write(0xF0); out.write(0x01); out.write(0x01);
        String b64 = base64(out.toByteArray());
        try {
            return URLEncoder.encode(b64, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Plain base64 (java.util.Base64 needs Android 8, the app runs on 7). */
    static String base64(byte[] b) {
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 0xFF) << 16 | (i + 1 < b.length ? (b[i + 1] & 0xFF) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 0xFF : 0);
            sb.append(abc.charAt(n >> 18 & 63)).append(abc.charAt(n >> 12 & 63));
            sb.append(i + 1 < b.length ? abc.charAt(n >> 6 & 63) : '=').append(i + 2 < b.length ? abc.charAt(n & 63) : '=');
        }
        return sb.toString();
    }

    /** First page of a YouTube video search with these filters. */
    public static SearchInfo search(StreamingService yt, SearchQueryHandler handler, String params)
            throws IOException, ExtractionException {
        YoutubeSearchExtractor ex = new YoutubeSearchExtractor(yt, handler) {
            @Override
            public void onFetchPage(Downloader downloader) throws IOException, ExtractionException {
                Localization loc = getExtractorLocalization();
                JsonObject body = YoutubeParsingHelper.prepareDesktopJsonBuilder(loc, getExtractorContentCountry())
                        .value("query", getSearchString())
                        .value("params", params)
                        .done();
                JsonObject data = YoutubeParsingHelper.getJsonPostResponse("search",
                        JsonWriter.string(body).getBytes(StandardCharsets.UTF_8), loc);
                try {
                    Field f = YoutubeSearchExtractor.class.getDeclaredField("initialData");
                    f.setAccessible(true);
                    f.set(this, data);
                } catch (ReflectiveOperationException e) {
                    throw new ExtractionException("Filtered search unavailable", e);
                }
            }
        };
        ex.fetchPage();
        return SearchInfo.getInfo(ex);
    }
}
