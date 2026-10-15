package com.ccs.pcbcreator.ui;

import android.graphics.Path;

import com.ccs.pcbcreator.core.BoardCutout;
import com.ccs.pcbcreator.core.Point;
import com.ccs.pcbcreator.core.Project;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Detached display contours for an already validated editor snapshot. Authoritative geometric
 * validation remains in BoardGeometry; UI snapshot installation performs no JTS work.
 */
final class BoardVisualGeometry {
    final List<List<Point>> contours;
    final Path material = new Path();
    final double left, top, right, bottom;

    BoardVisualGeometry(Project project) {
        List<List<Point>> loops = new ArrayList<>(project.cutouts.size() + 1);
        List<Point> outer =
                project.outline.isEmpty()
                        ? Arrays.asList(
                                new Point(0, 0),
                                new Point(project.boardWidth, 0),
                                new Point(project.boardWidth, project.boardHeight),
                                new Point(0, project.boardHeight))
                        : project.outline;
        loops.add(Collections.unmodifiableList(new ArrayList<>(outer)));
        for (BoardCutout cutout : project.cutouts)
            loops.add(Collections.unmodifiableList(new ArrayList<>(cutout.points)));
        contours = Collections.unmodifiableList(loops);
        material.setFillType(Path.FillType.EVEN_ODD);
        double minX = Double.POSITIVE_INFINITY,
                minY = Double.POSITIVE_INFINITY,
                maxX = Double.NEGATIVE_INFINITY,
                maxY = Double.NEGATIVE_INFINITY;
        for (List<Point> loop : contours) {
            for (int i = 0; i < loop.size(); i++) {
                Point point = loop.get(i);
                if (i == 0) material.moveTo((float) point.x, (float) point.y);
                else material.lineTo((float) point.x, (float) point.y);
            }
            material.close();
        }
        for (Point point : outer) {
            minX = Math.min(minX, point.x);
            minY = Math.min(minY, point.y);
            maxX = Math.max(maxX, point.x);
            maxY = Math.max(maxY, point.y);
        }
        left = minX;
        top = minY;
        right = maxX;
        bottom = maxY;
    }
}
