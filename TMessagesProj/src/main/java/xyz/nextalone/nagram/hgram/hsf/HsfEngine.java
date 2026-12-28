package xyz.nextalone.nagram.hgram.hsf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The picker and receiver share this closed registry. Register compiled descriptors here. */
public final class HsfEngine {
    public static final HsfEngine INSTALLED = new HsfEngine(ChatDrawing.INSTANCE, TextEffects.INSTANCE);

    private final Map<String, HsfModule<?>> registry;
    public final List<HsfModule<?>> modules;

    HsfEngine(HsfModule<?>... installed) {
        Map<String, HsfModule<?>> byId = new LinkedHashMap<>();
        for (HsfModule<?> module : installed) {
            if (!HsfWire.validId(module.id) || byId.put(module.id, module) != null) {
                throw new IllegalArgumentException("Invalid or duplicate HSF module id");
            }
        }
        registry = Collections.unmodifiableMap(byId);
        modules = Collections.unmodifiableList(new ArrayList<>(registry.values()));
    }

    /** Never expose the wire or unvalidated field map to the rendering hooks. */
    static final class Frame<T> {
        final HsfModule<T> module;
        final String text;
        private final T value;

        private Frame(HsfModule<T> module, T value, String text) {
            this.module = module;
            this.value = value;
            this.text = text;
        }

        HsfModule.Painter inline() { return module.inline(value); }
        HsfModule.Painter messageOverlay() { return module.messageOverlay(value); }
        HsfModule.Painter dialogOverlay() { return module.hasDialogEffect ? module.dialogOverlay(value) : null; }
        ChatDrawing.Drawing drawing() {
            return module == ChatDrawing.INSTANCE && value instanceof ChatDrawing.Drawing drawing ? drawing : null;
        }
        TextEffects.Effect effect() {
            return module == TextEffects.INSTANCE && value instanceof TextEffects.Effect effect ? effect : null;
        }
    }

    private static <T> Frame<T> validate(HsfModule<T> module, Map<String, Object> fields, String text) {
        T value = module.validate(fields);
        // Even a validator that overlooked an extra property cannot silently drop it.
        if (value == null || !fields.equals(module.serialize(value))) return null;
        return new Frame<>(module, value, text);
    }

    Frame<?> decode(String raw) {
        if (registry.isEmpty()) return null;
        try {
            HsfWire wire = HsfWire.decode(raw);
            if (wire == null) return null;
            HsfModule<?> module = registry.get(wire.module);
            return module == null ? null : validate(module, wire.fields, wire.text);
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    /** Only the local editor can create a pending selection. A received Frame has no send path. */
    public <T> Selection select(HsfModule<T> module, T choice) {
        if (choice == null || registry.get(module.id) != module) return null;
        try {
            Map<String, Object> fields = HsfWire.snapshot(module.serialize(choice));
            if (validate(module, fields, null) == null) return null;
            return new Selection(module, fields);
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    public static final class Selection {
        public final HsfModule<?> module;
        private final Map<String, Object> fields;

        private Selection(HsfModule<?> module, Map<String, Object> fields) {
            this.module = module;
            this.fields = fields;
        }

        String encode(String text, int maxLength) {
            try {
                return HsfWire.encode(module.id, fields, text, maxLength);
            } catch (IOException | RuntimeException invalid) {
                return null;
            }
        }
    }
}
