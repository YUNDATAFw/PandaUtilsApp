package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.SchemaViolationException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 3 P3-2: 可选 Schema 校验（OFF / LENIENT / STRICT）。
 *
 * <p>重点验证三件事：
 * <ul>
 * <li>默认 OFF 时行为完全不变；</li>
 * <li>STRICT 在写盘前拦截，失败不留下数据或 redo/undo 痕迹；</li>
 * <li>校验只作用于写入路径，undo/redo 等恢复路径必须能原样回放历史数据。</li>
 * </ul>
 */
public class SchemaValidationTest {

    private static final String NAME = "schema";

    private File dir;
    private LocalFileAccess access;

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("reg-schema").toFile();
        access = new LocalFileAccess(dir);
    }

    @After
    public void tearDown() {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.delete();
    }

    private RegistrySettings settings(SchemaRegistry.Mode mode) {
        return RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(false)
                .setSchemaMode(mode)
                .setSchemaRegistry(new SchemaRegistry()
                        .register(UserSchema.class)
                        .register(AdminSchema.class));
    }

    private Registry open(SchemaRegistry.Mode mode) {
        return new Registry(NAME, access, settings(mode));
    }

    private Registry openWithUndo(SchemaRegistry.Mode mode) {
        return new Registry(NAME, access, RegistrySettings.defaults()
                .setFlushIntervalMs(0)
                .setFlushDirtyThreshold(0)
                .setUndoEnabled(true)
                .setSchemaMode(mode)
                .setSchemaRegistry(new SchemaRegistry().register(UserSchema.class)));
    }

    private static SchemaRegistry registry() {
        return new SchemaRegistry().register(UserSchema.class);
    }

    // -------------------------------------------------------------------- OFF

    @Test
    public void off_mode_keeps_legacy_behaviour() {
        Registry registry = open(SchemaRegistry.Mode.OFF);
        try {
            registry.set("user.age", "not-an-int");
            registry.set("user.role", "guest");
            assertEquals("not-an-int", registry.get("user.age"));
            assertTrue(registry.getLastSchemaViolations().isEmpty());
        } finally {
            registry.close();
        }
    }

    // ---------------------------------------------------------------- LENIENT

    @Test
    public void lenient_mode_writes_and_records_violation() {
        Registry registry = open(SchemaRegistry.Mode.LENIENT);
        try {
            registry.set("user.age", 200L);

            assertEquals(200, ((Number) registry.get("user.age")).intValue());
            List<SchemaRegistry.Violation> violations = registry.getLastSchemaViolations();
            assertEquals(1, violations.size());
            assertEquals("user.age", violations.get(0).getKey());
            assertEquals("range", violations.get(0).getRule());
            assertTrue(violations.get(0).getMessage().contains("user.age"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void lenient_violations_are_cleared_by_the_next_valid_write() {
        Registry registry = open(SchemaRegistry.Mode.LENIENT);
        try {
            registry.set("user.age", 200L);
            assertEquals(1, registry.getLastSchemaViolations().size());

            registry.set("user.age", 20L);
            assertTrue(registry.getLastSchemaViolations().isEmpty());
        } finally {
            registry.close();
        }
    }

    // ----------------------------------------------------------------- STRICT

    @Test
    public void strict_mode_rejects_wrong_type_and_keeps_previous_value() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            registry.set("user.age", 10L);
            try {
                registry.set("user.age", "not-an-int");
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                assertTrue(expected.getMessage().contains("user.age"));
                assertTrue(expected.getMessage().contains("int"));
                assertTrue(expected.getMessage().contains("string"));
                assertEquals("user.age", expected.getKey());
                assertEquals("int", expected.getExpected());
                assertFalse(expected.getViolations().isEmpty());
            }
            assertEquals(10, ((Number) registry.get("user.age")).intValue());
        } finally {
            registry.close();
        }
    }

    @Test
    public void strict_mode_rejects_out_of_range_value_without_creating_key() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            try {
                registry.set("user.age", 200L);
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                assertEquals("range", expected.getViolations().get(0).getRule());
                assertTrue(expected.getMessage().contains("[0, 150]"));
            }
            assertFalse(registry.exists("user.age"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void strict_mode_rejects_value_outside_allowed_enum() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            try {
                registry.set("user.role", "guest");
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                assertEquals("allowed", expected.getViolations().get(0).getRule());
                assertTrue(expected.getMessage().contains("admin"));
            }
            assertFalse(registry.exists("user.role"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void strict_mode_accepts_valid_values() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            registry.set("user.age", 42L);
            registry.set("user.role", "admin");
            registry.set("user.name", "Panda");

            assertEquals(42, ((Number) registry.get("user.age")).intValue());
            assertEquals("admin", registry.get("user.role"));
            assertEquals("Panda", registry.get("user.name"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void strict_mode_allows_undeclared_fields() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            // schema 只约束声明过的字段；扩展字段不能被「一写就报错」卡住
            registry.set("user.note", "free text");
            assertEquals("free text", registry.get("user.note"));
        } finally {
            registry.close();
        }
    }

    @Test
    public void longest_prefix_wins() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            // user.level 不在 user. 的规则里 → 放行
            registry.set("user.level", 3L);

            // user.admin.level 命中更具体的 admin schema → 只接受 string
            try {
                registry.set("user.admin.level", 3L);
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                assertEquals("user.admin.level", expected.getKey());
            }
            registry.set("user.admin.level", "root");
        } finally {
            registry.close();
        }
    }

    // ------------------------------------------------------- strict + retype

    @Test
    public void retype_runs_schema_validation_before_mutating() throws IOException {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            registry.set("user.age", 10L);
            try {
                registry.retype("user.age", Serializer.STRING, "abc");
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                assertEquals("user.age", expected.getKey());
            }

            assertEquals(10, ((Number) registry.get("user.age")).intValue());
        } finally {
            registry.close();
        }
        assertEquals(Serializer.INT, typeOnDisk("user.age"));
    }

    // ------------------------------------------------------- strict + tx

    @Test
    public void transaction_rolls_back_when_a_write_violates_schema() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            Transaction tx = registry.beginTransaction();
            try {
                tx.set("user.age", 20L);
                tx.set("user.age", "bad");
                tx.commit();
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                // 回滚后事务内的第一条合法写入也不应该留下
            }
            assertFalse(registry.exists("user.age"));
        } finally {
            registry.close();
        }
    }

    // ------------------------------------------------------- undo/redo bypass

    @Test
    public void undo_redo_do_not_revalidate_history() {
        Registry registry = openWithUndo(SchemaRegistry.Mode.STRICT);
        try {
            registry.set("user.age", 10L);
            registry.set("user.age", 20L);

            registry.undo();
            assertEquals(10, ((Number) registry.get("user.age")).intValue());

            registry.redo();
            assertEquals(20, ((Number) registry.get("user.age")).intValue());
        } finally {
            registry.close();
        }
    }

    @Test
    public void reopening_with_strict_schema_still_reads_existing_data() {
        Registry lenient = open(SchemaRegistry.Mode.OFF);
        try {
            lenient.set("user.age", 999L); // 违反 range，但 OFF 模式允许
        } finally {
            lenient.close();
        }

        Registry strict = open(SchemaRegistry.Mode.STRICT);
        try {
            // 打开/读取路径不校验；只有写入才拦截
            assertEquals(999, ((Number) strict.get("user.age")).intValue());
        } finally {
            strict.close();
        }
    }

    // ------------------------------------------------------------ checkSchema

    @Test
    public void check_schema_reports_missing_required_fields() {
        Registry registry = open(SchemaRegistry.Mode.STRICT);
        try {
            registry.set("user.age", 42L);

            List<SchemaRegistry.Violation> violations = registry.checkSchema();
            assertEquals(1, violations.size());
            assertEquals("user.name", violations.get(0).getKey());
            assertEquals("required", violations.get(0).getRule());
        } finally {
            registry.close();
        }
    }

    @Test
    public void check_schema_is_noop_in_off_mode() {
        Registry registry = open(SchemaRegistry.Mode.OFF);
        try {
            registry.set("user.age", 999L);
            assertTrue(registry.checkSchema().isEmpty());
        } finally {
            registry.close();
        }
    }

    // --------------------------------------------------------- runtime switch

    @Test
    public void mode_can_be_switched_at_runtime() {
        Registry registry = open(SchemaRegistry.Mode.OFF);
        try {
            registry.set("user.age", "bad");

            registry.setSchemaMode(SchemaRegistry.Mode.STRICT);
            try {
                registry.set("user.age", 200L);
                fail("Expected SchemaViolationException");
            } catch (SchemaViolationException expected) {
                // expected
            }

            registry.setSchemaMode(SchemaRegistry.Mode.OFF);
            registry.set("user.age", 200L);
            assertEquals(200, ((Number) registry.get("user.age")).intValue());
        } finally {
            registry.close();
        }
    }

    // -------------------------------------------------------------- registry

    @Test
    public void register_rejects_classes_without_schema_annotation() {
        try {
            new SchemaRegistry().register(String.class);
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("@Schema"));
        }
    }

    @Test
    public void schema_registry_matches_prefixes_and_counts() {
        SchemaRegistry schemas = registry();
        assertEquals(1, schemas.size());
        assertTrue(schemas.hasRulesFor("user.age"));
        assertFalse(schemas.hasRulesFor("other.age"));
        assertTrue(schemas.validate("other.age", 1L, Serializer.INT).isEmpty());
        assertTrue(schemas.validate("user.unknown", 1L, Serializer.INT).isEmpty());
    }

    private int typeOnDisk(String key) throws IOException {
        FileBackend backend = FileBackend.open(NAME + ".regbin", access);
        return backend.getIndexTable().findByName(key).getTypeId();
    }

    @SuppressWarnings("unused")
    @Schema("user.")
    private static final class UserSchema {
        @Schema.Field(type = Serializer.INT, required = true, min = 0, max = 150)
        int age;

        @Schema.Field(type = Serializer.STRING, required = true)
        String name;

        @Schema.Field(type = Serializer.STRING, allowed = {"admin", "user"})
        String role;
    }

    @SuppressWarnings("unused")
    @Schema("user.admin.")
    private static final class AdminSchema {
        @Schema.Field(type = Serializer.STRING)
        String level;
    }
}
