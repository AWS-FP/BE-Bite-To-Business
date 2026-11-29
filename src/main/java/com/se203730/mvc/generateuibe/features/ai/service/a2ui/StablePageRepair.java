package com.se203730.mvc.generateuibe.features.ai.service.a2ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sửa bố cục trang AI đã lưu khi dữ liệu đổi (đổi ngôn ngữ mà có sản phẩm ngừng bán) để GIỮ NGUYÊN thiết kế thay vì
 * dựng lại trang khác.
 *
 * <ul>
 *   <li>Binding phần tử {@code /list/N}: đổi sang chỉ số mới; phần tử đã bị bỏ thì bỏ component đó.</li>
 *   <li>Component bind một danh sách nay rỗng thì bỏ.</li>
 *   <li>Bỏ dây chuyền: cha mất {@code child} hoặc hết {@code children} thì bỏ luôn cha (trừ root).</li>
 * </ul>
 * Không còn khối nội dung nào ngoài PageHeader thì trả null để nơi gọi dựng trang mới.
 */
public final class StablePageRepair {
    /** /list/N hoặc /list/N/field (danh sách có thể là /home/bestSelling). */
    private static final Pattern INDEXED = Pattern.compile("^(/[A-Za-z]+(?:/[A-Za-z]+)?)/(\\d+)(/.*)?$");
    private static final Set<String> FRAME = Set.of("Column", "Row", "Card", "Section", "LayoutGrid", "PageHeader",
            "Divider");

    private StablePageRepair() {
    }

    /**
     * @param layout message updateComponents đã lưu (không bị sửa; trả bản sao)
     * @param kept   với mỗi danh sách: chỉ số cũ của các phần tử còn lại, theo thứ tự mới
     * @return bố cục đã sửa, hoặc null nếu không còn nội dung để hiển thị
     */
    public static JsonNode repair(JsonNode layout, Map<String, List<Integer>> kept) {
        JsonNode copy = layout.deepCopy();
        JsonNode list = copy.path("updateComponents").path("components");
        if (!list.isArray()) return null;
        Map<String, ObjectNode> byId = new LinkedHashMap<>();
        for (JsonNode component : list) {
            if (component instanceof ObjectNode node) byId.put(node.path("id").asString(""), node);
        }
        Set<String> removed = new HashSet<>();
        for (Map.Entry<String, ObjectNode> entry : byId.entrySet()) {
            if (!rebind(entry.getValue(), kept)) removed.add(entry.getKey());
        }
        // Bỏ dây chuyền cho đến khi ổn định.
        boolean changed = !removed.isEmpty();
        while (changed) {
            changed = false;
            for (Map.Entry<String, ObjectNode> entry : byId.entrySet()) {
                String id = entry.getKey();
                if (removed.contains(id)) continue;
                ObjectNode node = entry.getValue();
                if (node.path("child").isString() && removed.contains(node.path("child").asString())) {
                    removed.add(id);
                    changed = true;
                    continue;
                }
                if (node.path("children").isArray()) {
                    ArrayNode kids = (ArrayNode) node.path("children");
                    ArrayNode left = kids.arrayNode();
                    kids.forEach(kid -> {
                        if (!removed.contains(kid.asString(""))) left.add(kid);
                    });
                    if (left.size() != kids.size()) {
                        node.set("children", left);
                        changed = true;
                        if (left.isEmpty() && !"root".equals(id)) removed.add(id);
                    }
                }
            }
        }
        if (removed.contains("root")) return null;
        ArrayNode rebuilt = ((ArrayNode) list).arrayNode();
        boolean content = false;
        for (Map.Entry<String, ObjectNode> entry : byId.entrySet()) {
            if (removed.contains(entry.getKey())) continue;
            rebuilt.add(entry.getValue());
            if (!FRAME.contains(entry.getValue().path("component").asString(""))) content = true;
        }
        if (!content) return null;
        ((ObjectNode) copy.path("updateComponents")).set("components", rebuilt);
        return copy;
    }

    /** Đổi mọi {"path": …} trong component theo dữ liệu mới; false nếu component phải bỏ. */
    private static boolean rebind(ObjectNode node, Map<String, List<Integer>> kept) {
        List<ObjectNode> bindings = new ArrayList<>();
        collect(node, bindings, true);
        for (ObjectNode binding : bindings) {
            String path = binding.path("path").asString("");
            Matcher indexed = INDEXED.matcher(path);
            if (indexed.matches() && kept.containsKey(indexed.group(1))) {
                int next = kept.get(indexed.group(1)).indexOf(Integer.parseInt(indexed.group(2)));
                if (next < 0) return false;
                binding.put("path", indexed.group(1) + "/" + next + (indexed.group(3) == null ? "" : indexed.group(3)));
            } else if (kept.containsKey(path) && kept.get(path).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static void collect(JsonNode value, List<ObjectNode> out, boolean top) {
        if (value instanceof ObjectNode object) {
            if (!top && object.path("path").isString()) out.add(object);
            object.properties().forEach(entry -> collect(entry.getValue(), out, false));
        } else if (value.isArray()) {
            value.forEach(item -> collect(item, out, false));
        }
    }
}
