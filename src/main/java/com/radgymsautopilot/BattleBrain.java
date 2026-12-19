package com.radgymsautopilot;

import com.cobblemon.mod.common.api.moves.MoveTemplate;
import com.cobblemon.mod.common.api.moves.Moves;
import com.cobblemon.mod.common.api.moves.categories.DamageCategory;
import com.cobblemon.mod.common.api.pokemon.stats.Stat;
import com.cobblemon.mod.common.api.pokemon.stats.Stats;
import com.cobblemon.mod.common.api.types.ElementalType;
import com.cobblemon.mod.common.battles.InBattleMove;
import com.cobblemon.mod.common.battles.MoveActionResponse;
import com.cobblemon.mod.common.battles.MoveTarget;
import com.cobblemon.mod.common.battles.ShowdownActionResponse;
import com.cobblemon.mod.common.battles.ShowdownMoveset;
import com.cobblemon.mod.common.battles.ShowdownPokemon;
import com.cobblemon.mod.common.battles.SwitchActionResponse;
import com.cobblemon.mod.common.battles.Targetable;
import com.cobblemon.mod.common.client.battle.ActiveClientBattlePokemon;
import com.cobblemon.mod.common.client.battle.ClientBattle;
import com.cobblemon.mod.common.client.battle.ClientBattlePokemon;
import com.cobblemon.mod.common.client.battle.SingleActionRequest;
import com.cobblemon.mod.common.pokemon.Species;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns pending Cobblemon battle requests into answers and submits them through the same
 * BattleSelectActionsPacket path the battle GUI uses. Works for singles, doubles and triples
 * (one SingleActionRequest per active Pok\u00e9mon, plus forced-switch requests).
 */
public final class BattleBrain {
    private static final Map<String, Map<String, Double>> TYPE_CHART = buildTypeChart();

    /** Answers every unanswered request, then submits if the battle finished choosing. */
    public void submit(ClientBattle battle) {
        if (battle == null) return;
        List<SingleActionRequest> requests = battle.getPendingActionRequests();
        if (requests == null || requests.isEmpty()) return;

        boolean changed = false;
        for (SingleActionRequest req : requests) {
            if (req.getResponse() != null) continue;
            ShowdownActionResponse response;
            if (req.getForceSwitch()) {
                response = chooseSwitch(req);
            } else {
                response = chooseMove(req);
            }
            if (response != null) {
                req.setResponse(response);
                changed = true;
            }
        }

        if (changed && battle.getFirstUnansweredRequest() == null) {
            battle.checkForFinishedChoosing();
        }
    }

    private ShowdownActionResponse chooseMove(SingleActionRequest req) {
        ShowdownMoveset moveset = req.getMoveSet();
        if (moveset == null) return null;
        List<InBattleMove> moves = moveset.getMoves();
        if (moves == null || moves.isEmpty()) return null;

        ActiveClientBattlePokemon active = req.getActivePokemon();
        if (active == null) return null;

        InBattleMove bestMove = null;
        Targetable bestTarget = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (InBattleMove m : moves) {
            if (!m.canBeUsed()) continue;
            MoveTemplate template = Moves.getByNameOrDummy(m.getId());
            double power = template.getPower();
            boolean mustUse = m.mustBeUsed();

            if (power > 0.0) {
                // Only score targets the move is actually allowed to hit. In doubles/triples
                // a single-target move can only reach adjacent opponents; targeting p2a across
                // the field is rejected as an invalid action.
                for (Targetable target : validOpponentTargets(active, template)) {
                    double score = scoreMove(template, active, target);
                    if (mustUse) score += 1_000_000.0;
                    if (score > bestScore) {
                        bestScore = score;
                        bestMove = m;
                        bestTarget = target;
                    }
                }
            }
        }

        // Fallback: any usable move (status moves, self-targets, etc.) so the turn still progresses.
        if (bestMove == null) {
            for (InBattleMove m : moves) {
                if (m.canBeUsed()) {
                    bestMove = m;
                    break;
                }
            }
        }

        if (bestMove == null) return null;

        String targetPnx;
        if (bestTarget != null) {
            targetPnx = bestTarget.getPNX();
        } else {
            MoveTemplate template = Moves.getByNameOrDummy(bestMove.getId());
            MoveTarget moveTarget = template.getTarget();
            if (isSelfOrAllyTarget(moveTarget)) {
                targetPnx = active.getPNX();
            } else {
                List<Targetable> opponents = validOpponentTargets(active, template);
                targetPnx = opponents.isEmpty() ? active.getPNX() : opponents.get(0).getPNX();
            }
        }
        return new MoveActionResponse(bestMove.getId(), targetPnx, null);
    }

    private List<Targetable> validOpponentTargets(ActiveClientBattlePokemon active, MoveTemplate template) {
        List<Targetable> out = new ArrayList<>();
        MoveTarget moveTarget = template.getTarget();
        if (moveTarget != null) {
            for (Targetable t : active.getMultiTargetList(moveTarget)) {
                if (!active.isAllied(t)) out.add(t);
            }
        }
        if (out.isEmpty()) {
            for (Targetable t : active.getAdjacentOpponents()) out.add(t);
        }
        if (out.isEmpty()) {
            Targetable opposite = active.getOppositeOpponent();
            if (opposite != null) out.add(opposite);
        }
        return out;
    }

    private boolean isSelfOrAllyTarget(MoveTarget target) {
        if (target == null) return false;
        return target == MoveTarget.self
                || target == MoveTarget.adjacentAlly
                || target == MoveTarget.adjacentAllyOrSelf
                || target == MoveTarget.allies
                || target == MoveTarget.allySide
                || target == MoveTarget.allyTeam;
    }

    private double scoreMove(MoveTemplate template, ActiveClientBattlePokemon active, Targetable target) {
        if (!(target instanceof ActiveClientBattlePokemon targetActive)) return 0.0;

        ClientBattlePokemon attacker = active.getBattlePokemon();
        ClientBattlePokemon defender = targetActive.getBattlePokemon();
        if (attacker == null || defender == null) return 0.0;

        Species attackSpecies = attacker.getSpecies();
        Species defendSpecies = defender.getSpecies();
        if (attackSpecies == null || defendSpecies == null) return 0.0;

        ElementalType atkType = template.getElementalType();
        double power = template.getPower();
        double accuracy = template.getAccuracy();
        if (accuracy <= 0.0) accuracy = 100.0;

        double stab = 1.0;
        if (sameType(attackSpecies.getPrimaryType(), atkType) || sameType(attackSpecies.getSecondaryType(), atkType)) {
            stab = 1.5;
        }

        double eff = effectiveness(
                atkType.getName(),
                defendSpecies.getPrimaryType() != null ? defendSpecies.getPrimaryType().getName() : null,
                defendSpecies.getSecondaryType() != null ? defendSpecies.getSecondaryType().getName() : null
        );

        DamageCategory category = template.getDamageCategory();
        boolean special = category != null && category.getName() != null
                && category.getName().toLowerCase().contains("special");

        double atkStat = baseStat(attackSpecies, special ? Stats.SPECIAL_ATTACK : Stats.ATTACK);
        double defStat = baseStat(defendSpecies, special ? Stats.SPECIAL_DEFENCE : Stats.DEFENCE);
        double level = attacker.getLevel();

        double damage = ((2.0 * level) / 5.0 + 2.0) * power * (atkStat / defStat) / 50.0 + 2.0;
        return damage * stab * eff * (accuracy / 100.0);
    }

    private ShowdownActionResponse chooseSwitch(SingleActionRequest req) {
        List<ShowdownPokemon> team = req.getSide() != null ? req.getSide().getPokemon() : null;
        if (team == null || team.isEmpty()) return null;

        ShowdownPokemon best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        ActiveClientBattlePokemon active = req.getActivePokemon();
        Species opponentSpecies = active != null && active.getBattlePokemon() != null
                ? active.getBattlePokemon().getSpecies()
                : null;

        for (ShowdownPokemon p : team) {
            if (p.getActive() || isFainted(p)) continue;
            double score = switchScore(p, opponentSpecies);
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }

        if (best == null) {
            for (ShowdownPokemon p : team) {
                if (!p.getActive() && !isFainted(p)) {
                    best = p;
                    break;
                }
            }
        }

        return best != null ? new SwitchActionResponse(best.getUuid()) : null;
    }

    private double switchScore(ShowdownPokemon p, Species opponentSpecies) {
        double hp = hpFraction(p);
        double score = hp * 100.0;

        if (opponentSpecies != null && opponentSpecies.getPrimaryType() != null) {
            String oppType = opponentSpecies.getPrimaryType().getName();
            double eff = effectiveness(oppType, p.getTypes() != null && !p.getTypes().isEmpty()
                    ? p.getTypes().toArray(new String[0]) : null);
            // Lower effectiveness against our candidate = safer switch-in.
            score -= eff * 20.0;
        }
        return score;
    }

    private boolean isFainted(ShowdownPokemon p) {
        String condition = p.getCondition();
        return condition != null && condition.contains("fnt");
    }

    private double hpFraction(ShowdownPokemon p) {
        String condition = p.getCondition();
        if (condition == null) return 1.0;
        String token = condition.split(" ")[0];
        int slash = token.indexOf('/');
        if (slash < 0) return 1.0;
        try {
            double cur = Double.parseDouble(token.substring(0, slash));
            double max = Double.parseDouble(token.substring(slash + 1));
            if (max <= 0.0) return 1.0;
            return Math.max(0.0, Math.min(1.0, cur / max));
        } catch (NumberFormatException e) {
            return 1.0;
        }
    }

    private boolean sameType(ElementalType a, ElementalType b) {
        if (a == null || b == null) return false;
        return a.getName() != null && a.getName().equalsIgnoreCase(b.getName());
    }

    private double baseStat(Species species, Stat stat) {
        Map<Stat, Integer> stats = species.getBaseStats();
        if (stats == null) return 50.0;
        Integer value = stats.get(stat);
        return value != null ? value.doubleValue() : 50.0;
    }

    private static double effectiveness(String attackType, String... defendTypes) {
        if (attackType == null || defendTypes == null) return 1.0;
        double mult = 1.0;
        Map<String, Double> row = TYPE_CHART.get(attackType.toLowerCase());
        if (row == null) return 1.0;
        for (String def : defendTypes) {
            if (def == null) continue;
            Double m = row.get(def.toLowerCase());
            if (m != null) mult *= m;
        }
        return mult;
    }

    private static Map<String, Map<String, Double>> buildTypeChart() {
        Map<String, Map<String, Double>> chart = new HashMap<>();

        chart.put("normal", row("rock", 0.5, "ghost", 0.0, "steel", 0.5));
        chart.put("fire", row("fire", 0.5, "water", 0.5, "grass", 2.0, "ice", 2.0, "bug", 2.0, "rock", 0.5, "dragon", 0.5, "steel", 2.0));
        chart.put("water", row("fire", 2.0, "water", 0.5, "grass", 0.5, "ground", 2.0, "rock", 2.0, "dragon", 0.5));
        chart.put("electric", row("water", 2.0, "electric", 0.5, "grass", 0.5, "ground", 0.0, "flying", 2.0, "dragon", 0.5));
        chart.put("grass", row("fire", 0.5, "water", 2.0, "grass", 0.5, "poison", 0.5, "ground", 2.0, "flying", 0.5, "bug", 0.5, "rock", 2.0, "dragon", 0.5, "steel", 0.5));
        chart.put("ice", row("fire", 0.5, "water", 0.5, "grass", 2.0, "ice", 0.5, "ground", 2.0, "flying", 2.0, "dragon", 2.0, "steel", 0.5));
        chart.put("fighting", row("normal", 2.0, "ice", 2.0, "poison", 0.5, "flying", 0.5, "psychic", 0.5, "bug", 0.5, "rock", 2.0, "ghost", 0.0, "dark", 2.0, "steel", 2.0, "fairy", 0.5));
        chart.put("poison", row("grass", 2.0, "poison", 0.5, "ground", 0.5, "rock", 0.5, "ghost", 0.5, "steel", 0.0, "fairy", 2.0));
        chart.put("ground", row("fire", 2.0, "electric", 2.0, "grass", 0.5, "poison", 2.0, "flying", 0.0, "bug", 0.5, "rock", 2.0, "steel", 2.0));
        chart.put("flying", row("electric", 0.5, "grass", 2.0, "fighting", 2.0, "bug", 2.0, "rock", 0.5, "steel", 0.5));
        chart.put("psychic", row("fighting", 2.0, "poison", 2.0, "psychic", 0.5, "dark", 0.0, "steel", 0.5));
        chart.put("bug", row("fire", 0.5, "grass", 2.0, "fighting", 0.5, "poison", 0.5, "flying", 0.5, "psychic", 2.0, "ghost", 0.5, "dark", 2.0, "steel", 0.5, "fairy", 0.5));
        chart.put("rock", row("fire", 2.0, "ice", 2.0, "fighting", 0.5, "ground", 0.5, "flying", 2.0, "bug", 2.0, "steel", 0.5));
        chart.put("ghost", row("normal", 0.0, "psychic", 2.0, "ghost", 2.0, "dark", 0.5));
        chart.put("dragon", row("dragon", 2.0, "steel", 0.5, "fairy", 0.0));
        chart.put("dark", row("fighting", 0.5, "psychic", 2.0, "ghost", 2.0, "dark", 0.5, "fairy", 0.5));
        chart.put("steel", row("fire", 0.5, "water", 0.5, "electric", 0.5, "ice", 2.0, "rock", 2.0, "steel", 0.5, "fairy", 2.0));
        chart.put("fairy", row("fire", 0.5, "fighting", 2.0, "poison", 0.5, "dragon", 2.0, "dark", 2.0, "steel", 0.5));

        return chart;
    }

    private static Map<String, Double> row(Object... pairs) {
        Map<String, Double> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put((String) pairs[i], (Double) pairs[i + 1]);
        }
        return map;
    }
}
