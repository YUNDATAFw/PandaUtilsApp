package cn.panda.utils.library;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 纯Java原生 URL构建工具（支持多域名）
 */
public class UrlBuilder {

    private static volatile UrlBuilder INSTANCE;
    private String defaultDomain;
    private final Map<String, String> domainMap = new HashMap<>();

    private UrlBuilder() {}

    // 单例获取
    public static UrlBuilder getInstance() {
        if (INSTANCE == null) {
            synchronized (UrlBuilder.class) {
                if (INSTANCE == null) {
                    INSTANCE = new UrlBuilder();
                }
            }
        }
        return INSTANCE;
    }

    // ===================== 域名初始化 =====================

    // 初始化默认域名
    public UrlBuilder init(String baseDomain) {
        this.defaultDomain = trimSlash(baseDomain);
        return this;
    }

    // 链式设置别名域名（入口）
    public DomainConfig alias(String alias) {
        if (alias == null || alias.isEmpty()) {
            throw new IllegalArgumentException("域名别名不能为空");
        }
        return new DomainConfig(alias);
    }

    // 获取默认域名
    public String getDefaultDomain() {
        return defaultDomain;
    }

    // 根据别名获取域名
    public String getDomain(String alias) {
        String domain = domainMap.get(alias);
        if (domain == null || domain.isEmpty()) {
            throw new IllegalArgumentException("域名别名不存在: " + alias);
        }
        return domain;
    }

    // ===================== 域名配置器 =====================
    public class DomainConfig {
        private final String alias;

        DomainConfig(String alias) {
            this.alias = alias;
        }

        // 设置域名并返回 UrlBuilder（支持继续链式）
        public UrlBuilder domain(String domain) {
            if (domain == null || domain.isEmpty()) {
                throw new IllegalArgumentException("域名不能为空");
            }
            domainMap.put(alias, trimSlash(domain));
            return UrlBuilder.this;
        }
    }

    // ===================== 链式入口（默认域名） =====================
    public Builder path(String segment) {
        return new Builder(defaultDomain).path(segment);
    }

    public Builder paths(String... segments) {
        return new Builder(defaultDomain).paths(segments);
    }

    public Builder longPath(String fullPath) {
        return new Builder(defaultDomain).longPath(fullPath);
    }

    // ===================== 链式入口（指定域名别名，单次） =====================
    public Builder path(String domainAlias, String segment) {
        return new Builder(getDomain(domainAlias)).path(segment);
    }

    public Builder paths(String domainAlias, String... segments) {
        return new Builder(getDomain(domainAlias)).paths(segments);
    }

    public Builder longPath(String domainAlias, String fullPath) {
        return new Builder(getDomain(domainAlias)).longPath(fullPath);
    }

    // ===================== 链式入口（选择别名后复用） =====================
    public Builder using(String domainAlias) {
        return new Builder(getDomain(domainAlias));
    }

    // ===================== URL构建器（内部类） =====================
    public class Builder {
        private final String baseUrl;
        private final List<String> pathList = new ArrayList<>();
        private final Map<String, String> paramMap = new LinkedHashMap<>();

        Builder(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public Builder path(String segment) {
            if (hasText(segment)) {
                pathList.add(trimSlash(segment));
            }
            return this;
        }

        public Builder paths(String... segments) {
            if (segments != null && segments.length > 0) {
                for (String s : segments) path(s);
            }
            return this;
        }

        public Builder longPath(String fullPath) {
            if (!hasText(fullPath)) return this;
            String clean = trimSlash(fullPath).replaceAll("/+", "/");
            String[] split = clean.split("/");
            for (String s : split) {
                if (hasText(s)) pathList.add(s);
            }
            return this;
        }

        public Builder removePath(int index) {
            if (index >= 0 && index < pathList.size()) pathList.remove(index);
            return this;
        }

        public Builder removeLastPath() {
            if (!pathList.isEmpty()) pathList.remove(pathList.size() - 1);
            return this;
        }

        public Builder clearPaths() {
            pathList.clear();
            return this;
        }

        public Builder param(String key, String value) {
            if (hasText(key)) paramMap.put(key, value == null ? "" : value);
            return this;
        }

        public Builder params(Map<String, String> params) {
            if (params != null && !params.isEmpty()) paramMap.putAll(params);
            return this;
        }

        public Builder removeParam(String key) {
            paramMap.remove(key);
            return this;
        }

        public Builder removeAllParam() {
            paramMap.clear();
            return this;
        }

        public Builder clearAll() {
            pathList.clear();
            paramMap.clear();
            return this;
        }

        public String build() {
            if (!hasText(baseUrl)) {
                throw new IllegalStateException("域名为空，请先调用 init() 初始化");
            }

            String pathStr = pathList.stream()
                    .filter(this::hasText)
                    .collect(Collectors.joining("/"));

            StringBuilder url = new StringBuilder(baseUrl);
            if (hasText(pathStr)) url.append("/").append(pathStr);

            if (!paramMap.isEmpty()) {
                url.append("?");
                String query = paramMap.entrySet().stream()
                        .map(e -> e.getKey() + "=" + e.getValue())
                        .collect(Collectors.joining("&"));
                url.append(query);
            }
            return url.toString();
        }

        private boolean hasText(String s) {
            return s != null && !s.trim().isEmpty();
        }
    }

    private static String trimSlash(String str) {
        if (str == null || str.isEmpty()) return "";
        String temp = str.replaceAll("/+", "/");
        if (temp.startsWith("/")) temp = temp.substring(1);
        if (temp.endsWith("/")) temp = temp.substring(0, temp.length() - 1);
        return temp;
    }
}
