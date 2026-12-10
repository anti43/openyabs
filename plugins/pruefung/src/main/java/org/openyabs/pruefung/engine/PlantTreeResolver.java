/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.pruefung.engine;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.openyabs.pruefung.engine.ConditionEvaluator.ConditionResult;
import org.openyabs.pruefung.engine.ConditionEvaluator.FieldResolver;
import org.openyabs.pruefung.engine.ConditionEvaluator.ResolvedField;
import org.openyabs.pruefung.engine.ConditionEvaluator.TruthValue;

/**
 * Resolves level-scoped and inherited ({@code wirksam.*}) catalog variables
 * along the actual ancestor chain in the plant tree, including RCBO dual-level
 * nodes, upstream RCDs above sub-distributions, and existential evaluation of
 * conditional inspection-interval proposals ({@code prueffristVorschlaege}).
 */
public final class PlantTreeResolver {

    public static final class TreeNode {

        public final String id;
        public final String ebene; // objekt | bereich | verteiler | rcd | stromkreis
        public final boolean istRcbo;
        public final Map<String, Object> fields;
        public final Map<String, FormulaEvaluator.Qualifier> qualifiers;
        public final List<TreeNode> children;
        public TreeNode parent;

        public TreeNode(String id, String ebene, boolean istRcbo,
                Map<String, Object> fields,
                Map<String, FormulaEvaluator.Qualifier> qualifiers,
                List<TreeNode> children) {
            this.id = id;
            this.ebene = ebene;
            this.istRcbo = istRcbo;
            this.fields = fields == null ? Collections.emptyMap() : fields;
            this.qualifiers = qualifiers == null ? Collections.emptyMap() : qualifiers;
            this.children = children == null ? Collections.emptyList() : children;
            for (TreeNode ch : this.children) {
                ch.parent = this;
            }
        }

        /**
         * @return list of levels this node acts as (RCBO circuits act as both {@code stromkreis} and {@code rcd})
         */
        public List<String> effectiveLevels() {
            if ("stromkreis".equals(ebene) && istRcbo) {
                return List.of("stromkreis", "rcd");
            }
            return List.of(ebene);
        }

        public boolean providesLevel(String targetLevel) {
            if (targetLevel.equals(ebene)) {
                return true;
            }
            return "stromkreis".equals(ebene) && istRcbo && "rcd".equals(targetLevel);
        }
    }

    private PlantTreeResolver() {
    }

    /**
     * Resolves any catalog variable ID (direct level variable or {@code wirksam.*})
     * starting from {@code node} and walking its actual ancestor chain to root.
     */
    public static ResolvedField resolve(TreeNode node, String catalogVarId, VariableCatalog catalog) {
        VariableCatalog.VariableDef def = catalog == null ? null : catalog.get(catalogVarId);
        String unit = def != null ? def.einheit : null;

        if (catalogVarId.startsWith("wirksam.")) {
            String suffix = catalogVarId.substring("wirksam.".length());
            boolean sawCandidateNode = false;
            String lastCandidateId = null;
            for (TreeNode cur = node; cur != null; cur = cur.parent) {
                // RCDs carry no inheritable fields per spec 2.3 and are skipped
                if ("rcd".equals(cur.ebene)) {
                    continue;
                }
                String candidateKey = cur.ebene + "." + suffix;
                if (catalog == null || catalog.get(candidateKey) != null) {
                    sawCandidateNode = true;
                    lastCandidateId = cur.id;
                    Object val = cur.fields.get(candidateKey);
                    if (val != null) {
                        return ResolvedField.present(val, unit, cur.id);
                    }
                }
            }
            return sawCandidateNode ? ResolvedField.missing(unit, lastCandidateId) : ResolvedField.absent();
        }

        int dot = catalogVarId.indexOf('.');
        String targetLevel = dot > 0 ? catalogVarId.substring(0, dot) : null;
        if (targetLevel == null || !VariableCatalog.LEVEL_RANK.containsKey(targetLevel)) {
            Object v = node.fields.get(catalogVarId);
            return v != null ? ResolvedField.present(v, unit, node.id) : ResolvedField.missing(unit, node.id);
        }

        // Walk actual ancestor chain to find the nearest node providing targetLevel
        for (TreeNode cur = node; cur != null; cur = cur.parent) {
            if (cur.providesLevel(targetLevel)) {
                Object val = cur.fields.get(catalogVarId);
                if (val != null) {
                    return ResolvedField.present(val, unit, cur.id);
                }
                return ResolvedField.missing(unit, cur.id);
            }
        }
        // No ancestor of targetLevel exists anywhere in the chain -> structurally absent!
        return ResolvedField.absent();
    }

    /**
     * Resolves the measurement qualifier for {@code catalogVarId} at the node
     * providing its value (propagating through {@code wirksam.*}).
     */
    public static FormulaEvaluator.Qualifier resolveQualifier(TreeNode node, String catalogVarId, VariableCatalog catalog) {
        if (catalogVarId.startsWith("wirksam.")) {
            String suffix = catalogVarId.substring("wirksam.".length());
            for (TreeNode cur = node; cur != null; cur = cur.parent) {
                if ("rcd".equals(cur.ebene)) {
                    continue;
                }
                String candidateKey = cur.ebene + "." + suffix;
                if (cur.fields.get(candidateKey) != null) {
                    return cur.qualifiers.getOrDefault(candidateKey, FormulaEvaluator.Qualifier.EQ);
                }
            }
            return FormulaEvaluator.Qualifier.EQ;
        }
        int dot = catalogVarId.indexOf('.');
        String targetLevel = dot > 0 ? catalogVarId.substring(0, dot) : null;
        for (TreeNode cur = node; cur != null; cur = cur.parent) {
            if (targetLevel == null || cur.providesLevel(targetLevel)) {
                return cur.qualifiers.getOrDefault(catalogVarId, FormulaEvaluator.Qualifier.EQ);
            }
        }
        return FormulaEvaluator.Qualifier.EQ;
    }

    public static FieldResolver resolverFor(TreeNode node, VariableCatalog catalog) {
        return varId -> resolve(node, varId, catalog);
    }

    /**
     * Finds a node by ID in the subtree rooted at {@code root}.
     */
    public static TreeNode findNode(TreeNode root, String id) {
        if (root == null) {
            return null;
        }
        if (id.equals(root.id)) {
            return root;
        }
        for (TreeNode ch : root.children) {
            TreeNode f = findNode(ch, id);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- Existential inspection-interval proposals

    public record IntervalProposalInput(String id, double months, JsonNode anwendbarWenn) {
    }

    public record OpenUnklarInterval(String proposalId, String nodeId) {
    }

    public static final class IntervalRecommendation {

        public final String status; // "vorschlag" | "unklar_offen" | "standard"
        public final Double recommendedMonths;
        public final String triggerProposalId;
        public final String triggerNodeId;
        public final List<OpenUnklarInterval> openUnklar;

        public IntervalRecommendation(String status, Double recommendedMonths,
                String triggerProposalId, String triggerNodeId, List<OpenUnklarInterval> openUnklar) {
            this.status = status;
            this.recommendedMonths = recommendedMonths;
            this.triggerProposalId = triggerProposalId;
            this.triggerNodeId = triggerNodeId;
            this.openUnklar = Collections.unmodifiableList(openUnklar);
        }
    }

    /**
     * Existentially evaluates {@code prueffristVorschlaege} across all provided
     * sub-area/distribution resolvers (Section 5 of spec).
     * <ul>
     * <li>Shortest matching proposal wins over {@code standardMonths}.</li>
     * <li>If any proposal evaluates to {@code UNKLAR} on any node AND its
     * interval is strictly shorter than the best known proposal (or default),
     * it blocks auto-prefill and returns {@code status = "unklar_offen"} with
     * all blocking {@code (proposalId, nodeId)} pairs.</li>
     * </ul>
     */
    public static IntervalRecommendation evaluateIntervalProposals(
            Double standardMonths,
            List<IntervalProposalInput> proposals,
            Map<String, FieldResolver> nodeResolvers,
            VariableCatalog catalog) {

        Double bestMatchedMonths = null;
        String bestProposalId = null;
        String bestNodeId = null;

        List<Map.Entry<IntervalProposalInput, String>> unklarCandidates = new ArrayList<Map.Entry<IntervalProposalInput, String>>();

        for (IntervalProposalInput prop : proposals) {
            for (Map.Entry<String, FieldResolver> entry : nodeResolvers.entrySet()) {
                String nodeId = entry.getKey();
                ConditionResult res = ConditionEvaluator.evaluate(prop.anwendbarWenn(), entry.getValue(), catalog);
                if (res.truthValue == TruthValue.WAHR) {
                    if (bestMatchedMonths == null || prop.months() < bestMatchedMonths) {
                        bestMatchedMonths = prop.months();
                        bestProposalId = prop.id();
                        bestNodeId = nodeId;
                    }
                } else if (res.truthValue == TruthValue.UNKLAR) {
                    unklarCandidates.add(Map.entry(prop, nodeId));
                }
            }
        }

        double baseline = bestMatchedMonths != null
                ? bestMatchedMonths
                : (standardMonths != null ? standardMonths : Double.POSITIVE_INFINITY);

        List<OpenUnklarInterval> blockingUnklar = new ArrayList<OpenUnklarInterval>();
        for (Map.Entry<IntervalProposalInput, String> u : unklarCandidates) {
            if (u.getKey().months() < baseline - 1e-12) {
                blockingUnklar.add(new OpenUnklarInterval(u.getKey().id(), u.getValue()));
            }
        }

        if (!blockingUnklar.isEmpty()) {
            return new IntervalRecommendation("unklar_offen", null, null, null, blockingUnklar);
        }
        if (bestMatchedMonths != null) {
            return new IntervalRecommendation("vorschlag", bestMatchedMonths, bestProposalId, bestNodeId, Collections.emptyList());
        }
        return new IntervalRecommendation("standard", standardMonths, null, null, Collections.emptyList());
    }

    /**
     * Collects all {@code bereich} and {@code verteiler} nodes in a plant tree
     * for existential {@code prueffristVorschlaege} evaluation.
     */
    public static Map<String, FieldResolver> collectAreaAndDistributionResolvers(TreeNode root, VariableCatalog catalog) {
        Map<String, FieldResolver> map = new LinkedHashMap<String, FieldResolver>();
        collectAreasRec(root, catalog, map);
        return map;
    }

    private static void collectAreasRec(TreeNode node, VariableCatalog catalog, Map<String, FieldResolver> out) {
        if (node == null) {
            return;
        }
        if ("bereich".equals(node.ebene) || "verteiler".equals(node.ebene)) {
            out.put(node.id, resolverFor(node, catalog));
        }
        for (TreeNode ch : node.children) {
            collectAreasRec(ch, catalog, out);
        }
    }
}
