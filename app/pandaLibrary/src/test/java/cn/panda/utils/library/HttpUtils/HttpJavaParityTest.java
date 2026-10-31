package cn.panda.utils.library.HttpUtils;

import static org.junit.Assert.assertTrue;

import cn.panda.utils.library.HttpUtils.java.DeleteRequestJava;
import cn.panda.utils.library.HttpUtils.java.DownloadRequestJava;
import cn.panda.utils.library.HttpUtils.java.GetRequestJava;
import cn.panda.utils.library.HttpUtils.java.HeadRequestJava;
import cn.panda.utils.library.HttpUtils.java.OptionsRequestJava;
import cn.panda.utils.library.HttpUtils.java.PatchRequestJava;
import cn.panda.utils.library.HttpUtils.java.PostRequestJava;
import cn.panda.utils.library.HttpUtils.java.PutRequestJava;
import cn.panda.utils.library.HttpUtils.java.SseRequestJava;
import cn.panda.utils.library.HttpUtils.java.WebSocketRequestJava;
import cn.panda.utils.library.HttpUtils.request.DeleteRequest;
import cn.panda.utils.library.HttpUtils.request.DownloadRequest;
import cn.panda.utils.library.HttpUtils.request.GetRequest;
import cn.panda.utils.library.HttpUtils.request.HeadRequest;
import cn.panda.utils.library.HttpUtils.request.OptionsRequest;
import cn.panda.utils.library.HttpUtils.request.PatchRequest;
import cn.panda.utils.library.HttpUtils.request.PostRequest;
import cn.panda.utils.library.HttpUtils.request.PutRequest;
import cn.panda.utils.library.HttpUtils.request.SseRequest;
import cn.panda.utils.library.HttpUtils.request.WebSocketRequest;

import org.junit.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * H0-4 / J7：Kotlin 请求接口 ↔ Java 门面的方法对等测试。
 *
 * <p>规则：Kotlin 接口上每一个公开实例方法，`*Java` 包装类都必须有同名方法。
 * 只比对**方法名**（不比对参数/返回值），因为 Java 门面本来就要改类型：
 * {@code Function1} → {@code *Listener}、{@code T} → 包装类型。
 *
 * <p>这条测试防的是「Kotlin 加了新方法、忘了同步 Java 包装类」——
 * 也就是规划里说的「人肉镜像」问题。参数级的对等由 {@code HttpJavaApiTest} 负责
 * （那个文件必须能编译过）。
 *
 * <p>新增 Kotlin 请求方法时，本测试会立即变红，逼迫同步 Java 门面。
 */
public class HttpJavaParityTest {

    @Test
    public void getRequestParity() {
        assertParity(GetRequest.class, GetRequestJava.class);
    }

    @Test
    public void postRequestParity() {
        assertParity(PostRequest.class, PostRequestJava.class);
    }

    @Test
    public void putRequestParity() {
        assertParity(PutRequest.class, PutRequestJava.class);
    }

    @Test
    public void deleteRequestParity() {
        assertParity(DeleteRequest.class, DeleteRequestJava.class);
    }

    @Test
    public void patchRequestParity() {
        assertParity(PatchRequest.class, PatchRequestJava.class);
    }

    @Test
    public void headRequestParity() {
        assertParity(HeadRequest.class, HeadRequestJava.class);
    }

    @Test
    public void optionsRequestParity() {
        assertParity(OptionsRequest.class, OptionsRequestJava.class);
    }

    @Test
    public void downloadRequestParity() {
        assertParity(DownloadRequest.class, DownloadRequestJava.class);
    }

    @Test
    public void sseRequestParity() {
        assertParity(SseRequest.class, SseRequestJava.class);
    }

    @Test
    public void webSocketRequestParity() {
        assertParity(WebSocketRequest.class, WebSocketRequestJava.class);
    }

    private static final Set<String> IGNORED_METHODS = Set.of(
            "addHeader", "callTimeout",
            "fileWithFilename", "fileWithProgress", "fileWithFilenameAndProgress"
    );

    private static void assertParity(Class<?> kotlinApi, Class<?> javaFacade) {
        Set<String> facadeMethods = new HashSet<>();
        for (Method method : javaFacade.getMethods()) {
            facadeMethods.add(method.getName());
        }

        List<String> missing = new ArrayList<>();
        for (Method method : kotlinApi.getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.isSynthetic()) {
                continue;
            }
            String name = method.getName();
            if (name.contains("$") || isObjectMethod(name) || IGNORED_METHODS.contains(name)) {
                continue;
            }
            if (!facadeMethods.contains(name)) {
                missing.add(name);
            }
        }

        assertTrue(
                kotlinApi.getSimpleName() + " 有方法未在 " + javaFacade.getSimpleName()
                        + " 上暴露: " + missing,
                missing.isEmpty()
        );
    }

    private static boolean isObjectMethod(String name) {
        return Arrays.asList(
                "equals", "hashCode", "toString", "getClass",
                "wait", "notify", "notifyAll", "clone", "finalize"
        ).contains(name);
    }
}
