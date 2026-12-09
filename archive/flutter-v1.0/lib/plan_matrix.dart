import 'package:flutter/material.dart';
import 'package:two_dimensional_scrollables/two_dimensional_scrollables.dart';

import 'allocation.dart';

const itemColors = [Color(0xff78b5ff), Color(0xff56d5a8), Color(0xffffbf65)];
const panelColor = Color(0xff141e2d);
const lineColor = Color(0xff2a394e);
const muted = Color(0xffa9b9cd);
const success = Color(0xff66dcb5);

class PlanMatrix extends StatelessWidget {
  const PlanMatrix(this.plan, {super.key});
  final Plan plan;

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(
      builder: (context, box) {
        const nameWidth = 112.0;
        const quotaWidth = 60.0;
        const totalColumn = dayCount + 1;
        final dayWidth = ((box.maxWidth - nameWidth - quotaWidth) / dayCount)
            .clamp(82.0, double.infinity);
        return ClipRRect(
          borderRadius: BorderRadius.circular(12),
          child: ColoredBox(
            color: panelColor,
            child: TableView.builder(
              pinnedColumnCount: 1,
              pinnedRowCount: 1,
              columnCount: dayCount + 2,
              rowCount: plan.players.length + 1,
              columnBuilder: (column) => TableSpan(
                extent: FixedTableSpanExtent(switch (column) {
                  0 => nameWidth,
                  totalColumn => quotaWidth,
                  _ => dayWidth,
                }),
              ),
              rowBuilder: (row) =>
                  TableSpan(extent: FixedTableSpanExtent(row == 0 ? 38 : 47)),
              cellBuilder: (context, cell) {
                final heading = cell.row == 0;
                final first = cell.column == 0;
                final last = cell.column == totalColumn;
                final row = heading ? null : plan.players[cell.row - 1];
                final Widget content;
                if (heading) {
                  content = Text(
                    first ? '玩家' : (last ? '合计' : 'D${cell.column}'),
                    style: const TextStyle(
                      color: muted,
                      fontWeight: FontWeight.w600,
                    ),
                  );
                } else if (first) {
                  content = Tooltip(
                    message: row!.name,
                    child: Text(
                      row.name,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  );
                } else if (last) {
                  content = Text('${row!.quota}');
                } else {
                  final mask = row!.days[cell.column - 1];
                  content = mask == 0
                      ? const Text('—', style: TextStyle(color: muted))
                      : Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            for (var index = 0; index < itemCount; index++)
                              if (mask & (1 << index) != 0)
                                Padding(
                                  padding: const EdgeInsets.symmetric(
                                    horizontal: 1,
                                  ),
                                  child: ItemBadge(
                                    index,
                                    name: plan.items[index],
                                  ),
                                ),
                          ],
                        );
                }
                return TableViewCell(
                  child: Container(
                    alignment: first ? Alignment.centerLeft : Alignment.center,
                    padding: EdgeInsets.only(
                      left: first ? 12 : 0,
                      right: first ? 8 : 0,
                    ),
                    decoration: BoxDecoration(
                      color: heading
                          ? const Color(0xff1c2b40)
                          : (first || cell.row.isOdd
                                ? panelColor
                                : const Color(0xff182435)),
                      border: Border(
                        bottom: const BorderSide(color: lineColor),
                        right: first
                            ? const BorderSide(color: lineColor)
                            : BorderSide.none,
                      ),
                    ),
                    child: content,
                  ),
                );
              },
            ),
          ),
        );
      },
    );
  }
}

class ItemBadge extends StatelessWidget {
  const ItemBadge(this.index, {this.name, super.key});
  final int index;
  final String? name;

  @override
  Widget build(BuildContext context) {
    final color = itemColors[index];
    return Tooltip(
      message: name ?? '道具 ${'ABC'[index]}',
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 5, vertical: 3),
        decoration: BoxDecoration(
          color: color.withValues(alpha: .18),
          borderRadius: BorderRadius.circular(4),
        ),
        child: Text(
          'ABC'[index],
          style: TextStyle(
            fontSize: 12,
            color: color,
            fontWeight: FontWeight.w700,
          ),
        ),
      ),
    );
  }
}
