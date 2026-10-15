package com.ccs.pcbcreator.workspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import com.ccs.pcbcreator.core.*;
import com.ccs.pcbcreator.ui.Ui;
import java.util.*;
import java.util.function.*;

/**
 * Native explicit bus editor. Dialogs own drafts; the existing schematic Host owns isolated,
 * validated, undoable transactions. Terminals and mapping pairs are selected by stable IDs.
 */
public final class BusController {
  private final Activity activity;
  private final SchematicController.Host host;

  public BusController(Activity activity, SchematicController.Host host) {
    this.activity = Objects.requireNonNull(activity);
    this.host = Objects.requireNonNull(host);
  }

  private String t(String en, String uk) {
    return "uk".equals(activity.getResources().getConfiguration().getLocales().get(0).getLanguage())
        ? uk
        : en;
  }

  /** Lists only the active sheet's bundles. Native dialogs do not retain a document snapshot. */
  public void showBuses() {
    Project p = host.project();
    List<SchematicBus> buses = new ArrayList<>();
    for (SchematicBus b : p.buses) if (b.sheetId.equals(host.sheetId())) buses.add(b);
    String[] labels = new String[buses.size() + 1];
    labels[0] = t("Create bus", "Створити шину");
    for (int i = 0; i < buses.size(); i++)
      labels[i + 1] = buses.get(i).name + " [" + buses.get(i).members.size() + "]";
    choose(
        t("Schematic buses", "Шини схеми"),
        labels,
        index -> {
          if (index == 0) createBus();
          else manage(buses.get(index - 1).id);
        });
  }

  /** Bounded native draft form; the actual canvas drawing editor can call manage by bus ID. */
  public void createBus() {
    String sheet = host.sheetId();
    LinearLayout form = Ui.column(activity);
    EditText name = input(form, "DATA", t("Bus name", "Назва шини"));
    Spinner kind =
        spinner(
            form,
            new String[] {t("Range", "Діапазон"), t("Alias list", "Список сигналів")},
            t("Member form", "Форма членів"));
    EditText members =
        input(
            form,
            "DATA[7..0]",
            t("Range or comma-separated members", "Діапазон або сигнали через кому"));
    Spinner scope = scope(form, NetPort.LOCAL);
    EditText x1 = number(form, "80", t("Start X (mm)", "Початок X (мм)")),
        y1 = number(form, "20", t("Start Y (mm)", "Початок Y (мм)")),
        x2 = number(form, "80", t("End X (mm)", "Кінець X (мм)")),
        y2 = number(form, "60", t("End Y (mm)", "Кінець Y (мм)"));
    editable(
        t("Create schematic bus", "Створити шину схеми"),
        form,
        () -> {
          SchematicBus draft =
              kind.getSelectedItemPosition() == 0
                  ? BusTopology.range(value(members), sheet, scopeValue(scope))
                  : BusTopology.alias(value(name), sheet, scopeValue(scope), names(value(members)));
          draft.name = value(name);
          draft.points.add(new Point(coordinate(x1), coordinate(y1)));
          draft.points.add(new Point(coordinate(x2), coordinate(y2)));
          if (draft.points.get(0).distance(draft.points.get(1)) < .001)
            throw invalid(
                t("The bus drawing needs distinct endpoints", "Шина має мати різні кінці"));
          return host.edit(t("Create bus", "Створити шину"), p -> p.buses.add(draft.copy()));
        });
  }

  /** Stable-ID action menu. Missing/stale selections fail through Host.error. */
  public void manage(String busId) {
    try {
      SchematicBus b = bus(host.project(), busId);
      choose(
          b.name + " [" + b.members.size() + "]",
          new String[] {
            t("Open sheet", "Відкрити сторінку"),
            t("Rename bus", "Перейменувати шину"),
            t("Move drawing", "Перемістити малюнок"),
            t("Members", "Члени шини"),
            t("Add explicit tap", "Додати явний відвід"),
            t("Manage taps", "Керувати відводами"),
            t("Parent/child bindings", "Міжсторінкові зв'язки"),
            t("Delete bus", "Видалити шину")
          },
          action -> {
            switch (action) {
              case 0:
                host.activateSheet(bus(host.project(), busId).sheetId);
                break;
              case 1:
                renameBus(busId);
                break;
              case 2:
                moveDrawing(busId);
                break;
              case 3:
                showMembers(busId);
                break;
              case 4:
                createTap(busId);
                break;
              case 5:
                showTaps(busId);
                break;
              case 6:
                showBindings(busId);
                break;
              default:
                deleteBus(busId);
            }
          });
    } catch (Exception e) {
      host.error(e);
    }
  }

  private void renameBus(String id) {
    SchematicBus b = bus(host.project(), id);
    LinearLayout form = Ui.column(activity);
    EditText field = input(form, b.name, t("Bus name", "Назва шини"));
    editable(
        t("Rename bus", "Перейменувати шину"),
        form,
        () ->
            host.edit(t("Rename bus", "Перейменувати шину"), p -> bus(p, id).name = value(field)));
  }

  private void moveDrawing(String id) {
    LinearLayout form = Ui.column(activity);
    EditText dx = number(form, "0", t("Move X (mm)", "Зсув X (мм)")),
        dy = number(form, "0", t("Move Y (mm)", "Зсув Y (мм)"));
    editable(
        t("Move bus drawing", "Перемістити малюнок шини"),
        form,
        () -> {
          double x = coordinate(dx), y = coordinate(dy);
          return host.edit(
              t("Move bus drawing", "Перемістити малюнок шини"),
              p -> {
                SchematicBus b = bus(p, id);
                for (int i = 0; i < b.points.size(); i++) {
                  Point at = b.points.get(i);
                  b.points.set(i, new Point(at.x + x, at.y + y));
                }
                for (BusTap tap : p.busTaps)
                  if (tap.busId.equals(id)) {
                    tap.x += x;
                    tap.y += y;
                  }
              });
        });
  }

  public void showMembers(String busId) {
    try {
      SchematicBus b = bus(host.project(), busId);
      String[] labels = new String[b.members.size() + 1];
      labels[0] = t("Add members", "Додати члени");
      for (int i = 0; i < b.members.size(); i++)
        labels[i + 1] =
            (i + 1) + ". " + b.members.get(i).name + " [" + b.members.get(i).scope + "]";
      choose(
          t("Ordered bus members", "Впорядковані члени шини"),
          labels,
          index -> {
            if (index == 0) addMembers(busId);
            else memberActions(busId, b.members.get(index - 1).id);
          });
    } catch (Exception e) {
      host.error(e);
    }
  }

  private void addMembers(String id) {
    LinearLayout form = Ui.column(activity);
    Spinner kind =
        spinner(
            form,
            new String[] {t("Range", "Діапазон"), t("Alias list", "Список сигналів")},
            t("Member form", "Форма членів"));
    EditText field =
        input(
            form,
            "EXTRA[0..1]",
            t("Range or comma-separated members", "Діапазон або сигнали через кому"));
    Spinner scope = scope(form, NetPort.LOCAL);
    editable(
        t("Add bus members", "Додати члени шини"),
        form,
        () -> {
          SchematicBus current = bus(host.project(), id);
          SchematicBus draft =
              kind.getSelectedItemPosition() == 0
                  ? BusTopology.range(value(field), current.sheetId, scopeValue(scope))
                  : BusTopology.alias(
                      current.name, current.sheetId, scopeValue(scope), names(value(field)));
          return host.edit(
              t("Add bus members", "Додати члени шини"),
              p -> {
                SchematicBus actual = bus(p, id);
                if (p.busBindings.stream()
                    .anyMatch(b -> b.parentBusId.equals(id) || b.childBusId.equals(id)))
                  throw invalid(
                      t(
                          "Remove hierarchical bindings before changing bus width",
                          "Перед зміною ширини видаліть міжсторінкові зв'язки"));
                for (BusMember member : draft.members) actual.members.add(member.copy());
              });
        });
  }

  private void memberActions(String busId, String memberId) {
    BusMember m = member(host.project(), busId, memberId);
    choose(
        m.name + " [" + m.scope + "]",
        new String[] {
          t("Rename or change scope", "Назва або область видимості"),
          t("Move earlier", "Перемістити вище"),
          t("Move later", "Перемістити нижче"),
          t("Remove member", "Видалити члена")
        },
        action -> {
          if (action == 0) editMember(busId, memberId);
          else if (action == 3) removeMember(busId, memberId);
          else
            host.edit(
                t("Reorder bus members", "Змінити порядок членів шини"),
                p -> {
                  SchematicBus b = bus(p, busId);
                  int at = memberIndex(b, memberId), target = at + (action == 1 ? -1 : 1);
                  if (target < 0 || target >= b.members.size())
                    throw invalid(t("Member is already at this boundary", "Член уже на цій межі"));
                  Collections.swap(b.members, at, target);
                });
        });
  }

  private void editMember(String busId, String memberId) {
    BusMember current = member(host.project(), busId, memberId);
    LinearLayout form = Ui.column(activity);
    EditText name = input(form, current.name, t("Scalar member name", "Назва скалярного сигналу"));
    Spinner scope = scope(form, current.scope);
    form.addView(
        Ui.text(
            activity,
            t(
                "LOCAL renames stay on this sheet. GLOBAL renames affect every matching global"
                    + " label. GLOBAL scope connects matching names throughout the project.",
                "LOCAL перейменовує мітки лише цієї сторінки. GLOBAL перейменовує всі відповідні"
                    + " глобальні мітки. Глобальна область з'єднує однакові назви в усьому"
                    + " проекті."),
            14,
            Ui.MUTED));
    editable(
        t("Edit bus member", "Змінити члена шини"),
        form,
        () ->
            host.edit(
                t("Edit bus member", "Змінити члена шини"),
                p -> {
                  BusMember m = member(p, busId, memberId);
                  if (!m.name.equals(value(name)))
                    BusTopology.renameMember(p, memberId, value(name));
                  member(p, busId, memberId).scope = scopeValue(scope);
                }));
  }

  private void removeMember(String busId, String memberId) {
    Project p = host.project();
    BusMember m = member(p, busId, memberId);
    long taps = p.busTaps.stream().filter(t -> t.memberId.equals(memberId)).count(),
        bindings =
            p.busBindings.stream()
                .filter(b -> b.parentBusId.equals(busId) || b.childBusId.equals(busId))
                .count();
    review(
        t("Remove member", "Видалити члена"),
        m.name
            + "\n"
            + t("Remove attached taps: ", "Видалити приєднані відводи: ")
            + taps
            + "\n"
            + t(
                "Remove complete bindings affected by width: ",
                "Видалити повні зв'язки, на які впливає ширина: ")
            + bindings,
        () ->
            host.edit(
                t("Remove bus member", "Видалити члена шини"),
                candidate -> {
                  SchematicBus b = bus(candidate, busId);
                  if (b.members.size() == 1)
                    throw invalid(
                        t(
                            "Delete the bus to remove its last member",
                            "Для видалення останнього члена видаліть шину"));
                  member(candidate, busId, memberId);
                  candidate.busTaps.removeIf(t -> t.memberId.equals(memberId));
                  candidate.busBindings.removeIf(
                      h -> h.parentBusId.equals(busId) || h.childBusId.equals(busId));
                  b.members.removeIf(n -> n.id.equals(memberId));
                }));
  }

  public void deleteBus(String id) {
    safely(() -> deleteBusDraft(id));
  }

  private void deleteBusDraft(String id) {
    Project p = host.project();
    SchematicBus b = bus(p, id);
    long taps = p.busTaps.stream().filter(t -> t.busId.equals(id)).count(),
        bindings =
            p.busBindings.stream()
                .filter(h -> h.parentBusId.equals(id) || h.childBusId.equals(id))
                .count();
    review(
        t("Delete bus", "Видалити шину"),
        b.name
            + "\n"
            + t("Attached taps: ", "Приєднані відводи: ")
            + taps
            + "\n"
            + t("Complete hierarchical bindings: ", "Повні міжсторінкові зв'язки: ")
            + bindings,
        () ->
            host.edit(
                t("Delete bus", "Видалити шину"),
                candidate -> {
                  bus(candidate, id);
                  candidate.busTaps.removeIf(t -> t.busId.equals(id));
                  candidate.busBindings.removeIf(
                      h -> h.parentBusId.equals(id) || h.childBusId.equals(id));
                  candidate.buses.removeIf(n -> n.id.equals(id));
                }));
  }

  /** Explicit member, typed terminal and bounded anchor selection, followed by final review. */
  public void createTap(String id) {
    safely(() -> createTapDraft(id));
  }

  private void createTapDraft(String id) {
    SchematicBus b = bus(host.project(), id);
    String[] labels = new String[b.members.size()];
    for (int i = 0; i < labels.length; i++)
      labels[i] = b.members.get(i).name + " [" + b.members.get(i).scope + "]";
    choose(
        t("Choose bus member", "Оберіть члена шини"),
        labels,
        index -> {
          String memberId = b.members.get(index).id;
          chooseTerminal(
              b.sheetId,
              endpoint -> {
                BusTap draft = new BusTap();
                draft.busId = id;
                draft.memberId = memberId;
                draft.componentId = endpoint.componentId;
                draft.pin = endpoint.pin;
                draft.junctionId = endpoint.junctionId;
                Point anchor = bus(host.project(), id).points.get(0);
                LinearLayout form = Ui.column(activity);
                EditText
                    x =
                        number(
                            form,
                            Double.toString(anchor.x),
                            t("Bus anchor X (mm)", "Якір шини X (мм)")),
                    y =
                        number(
                            form,
                            Double.toString(anchor.y),
                            t("Bus anchor Y (mm)", "Якір шини Y (мм)"));
                form.addView(
                    Ui.text(
                        activity,
                        member(host.project(), id, memberId).name
                            + " → "
                            + terminalName(host.project(), endpoint),
                        16,
                        Ui.TEXT));
                editable(
                    t("Review explicit bus tap", "Перевірте явний відвід шини"),
                    form,
                    () -> {
                      draft.x = coordinate(x);
                      draft.y = coordinate(y);
                      return host.edit(
                          t("Add explicit bus tap", "Додати явний відвід шини"),
                          p -> {
                            member(p, id, memberId);
                            if (!bus(p, id)
                                .sheetId
                                .equals(new SchematicTopology.Index(p).sheet(endpoint)))
                              throw invalid(
                                  t(
                                      "Selected terminal moved to another sheet",
                                      "Обраний контакт перенесено на іншу сторінку"));
                            p.busTaps.add(draft.copy());
                          });
                    });
              });
        });
  }

  private void showTaps(String busId) {
    Project p = host.project();
    List<BusTap> taps = new ArrayList<>();
    for (BusTap tap : p.busTaps) if (tap.busId.equals(busId)) taps.add(tap);
    if (taps.isEmpty()) {
      createTap(busId);
      return;
    }
    String[] labels = new String[taps.size()];
    for (int i = 0; i < labels.length; i++) {
      BusTap tap = taps.get(i);
      labels[i] =
          member(p, busId, tap.memberId).name + " → " + terminalName(p, BusTopology.terminal(tap));
    }
    choose(
        t("Remove explicit tap", "Видалити явний відвід"),
        labels,
        index -> {
          BusTap tap = taps.get(index);
          review(
              t("Remove explicit tap", "Видалити явний відвід"),
              labels[index],
              () ->
                  host.edit(
                      t("Remove bus tap", "Видалити відвід шини"),
                      candidate -> {
                        if (candidate.busTaps.stream().noneMatch(t -> t.id.equals(tap.id)))
                          throw invalid(t("Tap no longer exists", "Відводу більше немає"));
                        candidate.busTaps.removeIf(t -> t.id.equals(tap.id));
                      }));
        });
  }

  private void showBindings(String busId) {
    Project p = host.project();
    bus(p, busId);
    List<BusBinding> bindings = new ArrayList<>();
    for (BusBinding h : p.busBindings)
      if (h.parentBusId.equals(busId) || h.childBusId.equals(busId)) bindings.add(h);
    String[] labels = new String[bindings.size() + 1];
    labels[0] = t("Create parent/child binding", "Створити міжсторінковий зв'язок");
    for (int i = 0; i < bindings.size(); i++)
      labels[i + 1] = bindings.get(i).name + " [" + bindings.get(i).pairs.size() + "]";
    choose(
        t("Bus bindings", "Зв'язки шин"),
        labels,
        index -> {
          if (index == 0) createBinding(busId);
          else {
            BusBinding h = bindings.get(index - 1);
            review(
                t("Remove bus binding", "Видалити зв'язок шин"),
                h.name,
                () ->
                    host.edit(
                        t("Remove bus binding", "Видалити зв'язок шин"),
                        candidate -> {
                          if (candidate.busBindings.stream().noneMatch(b -> b.id.equals(h.id)))
                            throw invalid(t("Binding no longer exists", "Зв'язку більше немає"));
                          candidate.busBindings.removeIf(b -> b.id.equals(h.id));
                        }));
          }
        });
  }

  /** Chooses a direct child bundle, then asks for every explicit member pair and a final review. */
  public void createBinding(String parentId) {
    safely(() -> createBindingDraft(parentId));
  }

  private void createBindingDraft(String parentId) {
    Project p = host.project();
    SchematicBus parent = bus(p, parentId);
    Set<String> childSheets = new HashSet<>();
    for (SchematicSheet s : p.sheets) if (s.parentId.equals(parent.sheetId)) childSheets.add(s.id);
    List<SchematicBus> children = new ArrayList<>();
    for (SchematicBus b : p.buses)
      if (childSheets.contains(b.sheetId) && b.members.size() == parent.members.size())
        children.add(b);
    if (children.isEmpty())
      throw invalid(
          t(
              "Create an equal-width bundle on a direct child page first",
              "Спершу створіть шину такої ж ширини на прямій дочірній сторінці"));
    String[] labels = new String[children.size()];
    for (int i = 0; i < labels.length; i++)
      labels[i] = sheetName(p, children.get(i).sheetId) + " / " + children.get(i).name;
    choose(
        t("Choose direct child bundle", "Оберіть шину прямої дочірньої сторінки"),
        labels,
        index -> {
          BusBinding draft = new BusBinding();
          draft.parentBusId = parentId;
          draft.childBusId = children.get(index).id;
          LinearLayout form = Ui.column(activity);
          EditText name = input(form, "BUS_LINK", t("Binding name", "Назва зв'язку"));
          Spinner direction =
              spinner(
                  form,
                  new String[] {
                    t("Bidirectional", "Двонапрямний"),
                    t("Input", "Вхід"),
                    t("Output", "Вихід"),
                    t("Passive", "Пасивний")
                  },
                  t("Binding direction", "Напрям зв'язку"));
          editable(
              t("Explicit member mapping", "Явне зіставлення членів"),
              form,
              () -> {
                draft.name = value(name);
                draft.direction =
                    new String[] {"bidirectional", "input", "output", "passive"}
                        [direction.getSelectedItemPosition()];
                if (draft.name.isEmpty() || draft.name.length() > 64)
                  throw invalid(
                      t(
                          "Binding name must have 1..64 characters",
                          "Назва зв'язку має містити 1..64 символи"));
                mapPair(
                    draft,
                    new ArrayList<>(bus(host.project(), parentId).members),
                    new HashSet<>(),
                    0);
                return true;
              });
        });
  }

  private void mapPair(BusBinding draft, List<BusMember> order, Set<String> used, int index) {
    if (index == order.size()) {
      reviewBinding(draft);
      return;
    }
    Project p = host.project();
    SchematicBus parent = bus(p, draft.parentBusId), child = bus(p, draft.childBusId);
    if (parent.members.size() != child.members.size() || parent.members.size() != order.size())
      throw invalid(
          t(
              "Bus widths changed while mapping; correct the bundles before continuing",
              "Ширини шин змінилися під час зіставлення; спершу виправте шини"));
    String memberId = order.get(index).id;
    BusMember m = member(p, parent.id, memberId);
    List<BusMember> choices = new ArrayList<>();
    for (BusMember n : child.members) if (!used.contains(n.id)) choices.add(n);
    if (choices.isEmpty())
      throw invalid(
          t(
              "No unassigned child member remains",
              "Не залишилося невибраних членів дочірньої шини"));
    String[] labels = new String[choices.size()];
    for (int i = 0; i < labels.length; i++)
      labels[i] = choices.get(i).name + " [" + choices.get(i).scope + "]";
    choose(
        (index + 1) + "/" + order.size() + " · " + m.name + " →",
        labels,
        which -> {
          String chosen = choices.get(which).id;
          draft.pairs.add(new BusBinding.MemberPair(memberId, chosen));
          used.add(chosen);
          mapPair(draft, order, used, index + 1);
        });
  }

  private void reviewBinding(BusBinding draft) {
    Project p = host.project();
    SchematicBus parent = bus(p, draft.parentBusId), child = bus(p, draft.childBusId);
    LinearLayout form = Ui.column(activity);
    EditText name = input(form, draft.name, t("Binding name", "Назва зв'язку"));
    Spinner direction =
        spinner(
            form,
            new String[] {
              t("Bidirectional", "Двонапрямний"),
              t("Input", "Вхід"),
              t("Output", "Вихід"),
              t("Passive", "Пасивний")
            },
            t("Binding direction", "Напрям зв'язку"));
    direction.setSelection(
        Arrays.asList("bidirectional", "input", "output", "passive").indexOf(draft.direction));
    StringBuilder summary =
        new StringBuilder(sheetName(p, parent.sheetId))
            .append(" → ")
            .append(sheetName(p, child.sheetId))
            .append("\n\n");
    for (BusBinding.MemberPair pair : draft.pairs) {
      BusMember a = member(p, parent.id, pair.parentMemberId),
          b = member(p, child.id, pair.childMemberId);
      summary
          .append(a.name)
          .append(" [")
          .append(a.scope)
          .append("] → ")
          .append(b.name)
          .append(" [")
          .append(b.scope)
          .append("]\n");
    }
    form.addView(Ui.text(activity, summary.toString(), 16, Ui.TEXT));
    AlertDialog[] current = new AlertDialog[1];
    form.addView(
        Ui.button(
            activity,
            t("Revise member mapping", "Переглянути зіставлення членів"),
            () -> {
              try {
                draft.name = value(name);
                draft.direction =
                    new String[] {"bidirectional", "input", "output", "passive"}
                        [direction.getSelectedItemPosition()];
                List<BusMember> order =
                    new ArrayList<>(bus(host.project(), draft.parentBusId).members);
                draft.pairs.clear();
                mapPair(draft, order, new HashSet<>(), 0);
                current[0].dismiss();
              } catch (Exception e) {
                host.error(e);
              }
            }));
    current[0] =
        editable(
            t("Review complete bus mapping", "Перевірте повне зіставлення шин"),
            form,
            () -> {
              draft.name = value(name);
              draft.direction =
                  new String[] {"bidirectional", "input", "output", "passive"}
                      [direction.getSelectedItemPosition()];
              return host.edit(
                  t("Connect bus members between sheets", "З'єднати члени шин між сторінками"),
                  candidate -> {
                    bus(candidate, draft.parentBusId);
                    bus(candidate, draft.childBusId);
                    candidate.busBindings.add(draft.copy());
                  });
            });
  }

  private void chooseTerminal(String sheet, Consumer<SchematicTopology.Endpoint> chosen) {
    choose(
        t("Terminal type", "Тип контакту"),
        new String[] {t("Component pin", "Вивід компонента"), t("Junction", "Вузол з'єднання")},
        kind -> {
          Project p = host.project();
          if (kind == 1) {
            List<Junction> nodes = new ArrayList<>();
            for (Junction j : p.junctions) if (j.sheetId.equals(sheet)) nodes.add(j);
            if (nodes.isEmpty())
              throw invalid(
                  t(
                      "Place a junction on this sheet first",
                      "Спершу розмістіть вузол на цій сторінці"));
            String[] labels = new String[nodes.size()];
            for (int i = 0; i < labels.length; i++) {
              Junction j = nodes.get(i);
              labels[i] = j.id + " · " + j.net + " · " + j.x + ", " + j.y;
            }
            choose(
                t("Choose actual junction", "Оберіть справжній вузол"),
                labels,
                index -> chosen.accept(SchematicTopology.Endpoint.junction(nodes.get(index).id)));
            return;
          }
          List<Component> components = new ArrayList<>();
          for (Component c : p.components) if (c.sheetId.equals(sheet)) components.add(c);
          if (components.isEmpty())
            throw invalid(
                t(
                    "Place a component on this sheet first",
                    "Спершу розмістіть компонент на цій сторінці"));
          String[] labels = new String[components.size()];
          for (int i = 0; i < labels.length; i++)
            labels[i] = components.get(i).reference + " · " + components.get(i).value;
          choose(
              t("Choose component", "Оберіть компонент"),
              labels,
              index -> {
                Component c = components.get(index);
                Project current = host.project();
                Component actual = current.component(c.id);
                if (actual == null || !actual.sheetId.equals(sheet))
                  throw invalid(
                      t(
                          "Selected component moved or was removed",
                          "Обраний компонент перенесено або видалено"));
                Part part = current.part(actual.libraryId);
                String[] pins = new String[part.pins.size()];
                for (int i = 0; i < pins.length; i++) {
                  Pin pin = part.pins.get(i);
                  pins[i] = pin.number + " · " + pin.name + " [" + pin.type + "]";
                }
                choose(
                    t("Choose numbered pin", "Оберіть нумерований вивід"),
                    pins,
                    which ->
                        chosen.accept(
                            SchematicTopology.Endpoint.pin(
                                actual.id, part.pins.get(which).number)));
              });
        });
  }

  private void safely(Runnable action) {
    try {
      action.run();
    } catch (Exception error) {
      host.error(error);
    }
  }

  private void choose(String title, String[] labels, IntConsumer action) {
    new AlertDialog.Builder(activity)
        .setTitle(title)
        .setItems(
            labels,
            (dialog, index) -> {
              try {
                action.accept(index);
              } catch (Exception e) {
                host.error(e);
              }
            })
        .setNegativeButton(t("Cancel", "Скасувати"), null)
        .show();
  }

  private void review(String title, String text, BooleanSupplier apply) {
    LinearLayout form = Ui.column(activity);
    form.addView(Ui.text(activity, text, 16, Ui.TEXT));
    editable(title, form, apply);
  }

  /** A rejected parse or host transaction leaves the dialog and its exact draft fields intact. */
  private AlertDialog editable(String title, View content, BooleanSupplier apply) {
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(content);
    AlertDialog dialog =
        new AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton(t("Apply", "Застосувати"), null)
            .setNegativeButton(t("Cancel", "Скасувати"), null)
            .create();
    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      try {
                        if (apply.getAsBoolean()) dialog.dismiss();
                      } catch (Exception e) {
                        host.error(e);
                      }
                    }));
    dialog.show();
    return dialog;
  }

  private EditText input(LinearLayout form, String initial, String hint) {
    EditText field = Ui.input(activity, initial, hint);
    field.setContentDescription(hint);
    form.addView(field);
    return field;
  }

  private EditText number(LinearLayout form, String initial, String hint) {
    EditText field = input(form, initial, hint);
    field.setInputType(
        InputType.TYPE_CLASS_NUMBER
            | InputType.TYPE_NUMBER_FLAG_DECIMAL
            | InputType.TYPE_NUMBER_FLAG_SIGNED);
    return field;
  }

  private Spinner spinner(LinearLayout form, String[] labels, String description) {
    Spinner field = new Spinner(activity);
    field.setAdapter(
        new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, labels));
    field.setContentDescription(description);
    form.addView(field);
    return field;
  }

  private Spinner scope(LinearLayout form, String scope) {
    Spinner spinner =
        spinner(
            form,
            new String[] {NetPort.LOCAL, NetPort.GLOBAL},
            t("Member scope", "Область видимості члена"));
    spinner.setSelection(NetPort.GLOBAL.equals(scope) ? 1 : 0);
    return spinner;
  }

  private static String scopeValue(Spinner scope) {
    return scope.getSelectedItemPosition() == 0 ? NetPort.LOCAL : NetPort.GLOBAL;
  }

  private static String value(EditText field) {
    return field.getText().toString().trim();
  }

  private static double coordinate(EditText field) {
    double value = Double.parseDouble(value(field));
    if (!Double.isFinite(value) || Math.abs(value) > 1_000_000)
      throw invalid("Coordinate must be finite and within ±1,000,000 mm");
    return value;
  }

  private static List<String> names(String text) {
    if (text.length() > 256 * 129) throw invalid("Bus alias text exceeds its 256-member budget");
    String[] split = text.split("[,;\\n]", -1);
    if (split.length > BusTopology.MAX_WIDTH) throw invalid("Bus width must be 1..256");
    List<String> names = new ArrayList<>();
    for (String name : split) {
      String cleaned = name.trim();
      if (cleaned.isEmpty()) throw invalid("Every alias member requires a scalar name");
      names.add(cleaned);
    }
    return names;
  }

  private static SchematicBus bus(Project p, String id) {
    for (SchematicBus b : p.buses) if (b.id.equals(id)) return b;
    throw invalid("Selected bus no longer exists");
  }

  private static BusMember member(Project p, String busId, String memberId) {
    SchematicBus b = bus(p, busId);
    return b.members.get(memberIndex(b, memberId));
  }

  private static int memberIndex(SchematicBus b, String id) {
    for (int i = 0; i < b.members.size(); i++) if (b.members.get(i).id.equals(id)) return i;
    throw invalid("Selected member no longer belongs to the bus");
  }

  private String sheetName(Project p, String id) {
    if (id.isEmpty()) return t("Root schematic", "Головна схема");
    for (SchematicSheet s : p.sheets) if (s.id.equals(id)) return s.name;
    throw invalid("Selected schematic page no longer exists");
  }

  private static String terminalName(Project p, SchematicTopology.Endpoint endpoint) {
    if (!endpoint.junctionId.isEmpty()) return "Junction " + endpoint.junctionId;
    Component c = p.component(endpoint.componentId);
    if (c == null) throw invalid("Selected component no longer exists");
    return c.reference + " / " + endpoint.pin;
  }

  private static IllegalArgumentException invalid(String text) {
    return new IllegalArgumentException(text);
  }
}
