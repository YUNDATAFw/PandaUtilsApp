package cn.panda.utils.library.MusicPlayer.lyric;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.panda.utils.library.MusicPlayer.model.LyricLine;

/**
 * 歌词解析器
 * 支持标准 LRC 格式：[mm:ss.xx] 或 [mm:ss.xxx]
 */
public class LyricParser {

    // 匹配时间标签的正则：支持 [00:39.51] 和 [00:39.510] 两种格式
    private static final Pattern TIME_PATTERN = Pattern.compile(
            "\\[(\\d{2}):(\\d{2})\\.(\\d{2,3})\\]"
    );

    /**
     * 解析 LRC 格式歌词文本
     * @param lrcText 原始歌词文本
     * @return 按时间排序的歌词行列表
     */
    public static List<LyricLine> parse(String lrcText) {
        if (lrcText == null || lrcText.trim().isEmpty()) {
            return new ArrayList<>();
        }

        List<LyricLine> result = new ArrayList<>();
        BufferedReader reader = new BufferedReader(new StringReader(lrcText));
        String line;
        int lineNumber = 0;

        try {
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;

                // 解析每一行，可能包含多个时间标签
                List<LyricLine> parsedLines = parseLine(line, lineNumber);
                result.addAll(parsedLines);
                lineNumber++;
            }
        } catch (IOException e) {
            e.printStackTrace();
        }

        // 按时间戳排序
        Collections.sort(result, new Comparator<LyricLine>() {
            @Override
            public int compare(LyricLine o1, LyricLine o2) {
                return Long.compare(o1.getTimeMs(), o2.getTimeMs());
            }
        });

        // 重新设置行号（排序后的顺序）
        for (int i = 0; i < result.size(); i++) {
            result.get(i).setLineNumber(i);
        }

        return result;
    }

    /**
     * 解析单行歌词，支持一行多标签的情况
     * 例如：[00:39.51][00:40.12]歌词内容
     */
    private static List<LyricLine> parseLine(String line, int originalLineNum) {
        List<LyricLine> lines = new ArrayList<>();

        Matcher matcher = TIME_PATTERN.matcher(line);
        List<Long> timeList = new ArrayList<>();

        // 提取所有时间标签
        while (matcher.find()) {
            long timeMs = parseTime(matcher.group(1), matcher.group(2), matcher.group(3));
            timeList.add(timeMs);
        }

        // 如果没有时间标签，可能是元数据或纯文本，跳过
        if (timeList.isEmpty()) {
            return lines;
        }

        // 提取歌词内容（时间标签后的内容）
        int contentStart = 0;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '[') {
                contentStart = line.indexOf(']', i) + 1;
                i = contentStart - 1;
            } else {
                break;
            }
        }

        String content = "";
        if (contentStart < line.length()) {
            content = line.substring(contentStart).trim();
        }

        // 为每个时间标签创建一行歌词
        for (Long timeMs : timeList) {
            lines.add(new LyricLine(timeMs, content, 0)); // 行号稍后统一设置
        }

        return lines;
    }

    /**
     * 解析时间字符串为毫秒
     * @param minutes 分钟
     * @param seconds 秒
     * @param millis 毫秒（2位或3位）
     */
    private static long parseTime(String minutes, String seconds, String millis) {
        long min = Long.parseLong(minutes);
        long sec = Long.parseLong(seconds);

        // 处理 2位(00-99) 或 3位(000-999) 毫秒
        long ms;
        if (millis.length() == 2) {
            // [00:39.51] -> 510ms
            ms = Long.parseLong(millis) * 10;
        } else {
            // [00:39.510] -> 510ms
            ms = Long.parseLong(millis);
        }

        return min * 60 * 1000 + sec * 1000 + ms;
    }

    /**
     * 查找当前播放时间对应的歌词行索引
     * @param lyricLines 歌词列表
     * @param currentTimeMs 当前播放时间（毫秒）
     * @return 当前应该显示的歌词行索引，-1 表示无匹配
     */
    public static int findCurrentLineIndex(List<LyricLine> lyricLines, long currentTimeMs) {
        if (lyricLines == null || lyricLines.isEmpty()) {
            return -1;
        }

        int left = 0;
        int right = lyricLines.size() - 1;
        int result = -1;

        // 二分查找最后一个时间 <= currentTimeMs 的行
        while (left <= right) {
            int mid = left + (right - left) / 2;
            long midTime = lyricLines.get(mid).getTimeMs();

            if (midTime <= currentTimeMs) {
                result = mid;
                left = mid + 1;
            } else {
                right = mid - 1;
            }
        }

        return result;
    }

    /**
     * 获取当前行及后续几行（用于显示）
     */
    public static List<LyricLine> getLinesAround(List<LyricLine> lyricLines,
                                                 int currentIndex,
                                                 int beforeCount,
                                                 int afterCount) {
        List<LyricLine> result = new ArrayList<>();
        if (lyricLines == null || currentIndex < 0) {
            return result;
        }

        int start = Math.max(0, currentIndex - beforeCount);
        int end = Math.min(lyricLines.size(), currentIndex + afterCount + 1);

        for (int i = start; i < end; i++) {
            result.add(lyricLines.get(i));
        }

        return result;
    }
}
