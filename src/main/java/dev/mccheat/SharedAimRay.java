package dev.mccheat;

import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Finds a ray through both boxes without enlarging either box or extending reach. */
public final class SharedAimRay {
    private SharedAimRay() { }

    public static Vec3d find(Vec3d eye, Box received, Box projected, double reach) {
        if (eye == null || received == null || projected == null || !finite(eye) || !valid(received)
                || !valid(projected) || !Double.isFinite(reach) || reach <= 0) return null;
        if (received.contains(eye) || projected.contains(eye)) {
            Box other = received.contains(eye) ? projected : received;
            if (other.contains(eye)) return eye.add(0, 0, reach);
            Vec3d nearest = new Vec3d(Math.max(other.minX, Math.min(other.maxX, eye.x)),
                    Math.max(other.minY, Math.min(other.maxY, eye.y)),
                    Math.max(other.minZ, Math.min(other.maxZ, eye.z)));
            for (double inset : new double[]{0.001, 0.01, 0.1, 1.0}) {
                Vec3d direction = nearest.lerp(other.getCenter(), inset).subtract(eye);
                if (direction.lengthSquared() < 1.0E-16) continue;
                Vec3d end = eye.add(direction.normalize().multiply(reach));
                if (finite(end) && intersects(received, eye, end) && intersects(projected, eye, end)) return end;
            }
            return null;
        }
        int axis = -1;
        double sign = 0, largestGap = 1.0E-6;
        double[] origin = {eye.x, eye.y, eye.z};
        double[] low = {Math.min(received.minX, projected.minX), Math.min(received.minY, projected.minY), Math.min(received.minZ, projected.minZ)};
        double[] high = {Math.max(received.maxX, projected.maxX), Math.max(received.maxY, projected.maxY), Math.max(received.maxZ, projected.maxZ)};
        for (int i = 0; i < 3; i++) {
            double positive = low[i] - origin[i], negative = origin[i] - high[i];
            if (Math.max(positive, negative) > largestGap) {
                axis = i;
                sign = positive >= negative ? 1 : -1;
                largestGap = Math.max(positive, negative);
            }
        }
        if (axis == -1) return null;
        // Perspective silhouettes can overlap even when the boxes share no volume.
        // A common forward plane keeps this convex intersection away from infinity.
        List<Vec3d> polygon = silhouette(eye, received, axis, sign);
        List<Vec3d> clip = silhouette(eye, projected, axis, sign);
        for (int edge = 0; edge < clip.size() && !polygon.isEmpty(); edge++) {
            Vec3d a = clip.get(edge), b = clip.get((edge + 1) % clip.size());
            List<Vec3d> result = new ArrayList<>();
            Vec3d previous = polygon.getLast();
            double previousSide = cross(a, b, previous);
            for (Vec3d current : polygon) {
                double currentSide = cross(a, b, current);
                if ((previousSide >= 0) != (currentSide >= 0)) {
                    double fraction = previousSide / (previousSide - currentSide);
                    result.add(previous.add(current.subtract(previous).multiply(fraction)));
                }
                if (currentSide >= 0) result.add(current);
                previous = current;
                previousSide = currentSide;
            }
            polygon = result;
        }
        if (polygon.size() < 3) return null;
        double u = 0, v = 0;
        for (Vec3d point : polygon) { u += point.x; v += point.y; }
        Vec3d center = new Vec3d(u / polygon.size(), v / polygon.size(), 0);
        Vec3d end = boundedRay(eye, center, axis, sign, reach, received, projected);
        if (end != null) return end;
        // The silhouette centroid may enter a distant box beyond reach while
        // a shallower part of the same common cone reaches both boxes. Search
        // inward from its vertices/edges, avoiding numerically fragile tangents.
        for (double inset : new double[]{0.25, 0.1, 0.025, 0.005}) {
            for (int index = 0; index < polygon.size(); index++) {
                Vec3d vertex = polygon.get(index);
                Vec3d edge = vertex.add(polygon.get((index + 1) % polygon.size())).multiply(0.5);
                for (Vec3d candidate : new Vec3d[]{vertex, edge}) {
                    end = boundedRay(eye, candidate.lerp(center, inset), axis, sign, reach, received, projected);
                    if (end != null) return end;
                }
            }
        }
        return null;
    }

    private static Vec3d boundedRay(Vec3d eye, Vec3d point, int axis, double sign,
                                   double reach, Box received, Box projected) {
        double[] direction = new double[3];
        direction[axis] = sign;
        direction[(axis + 1) % 3] = point.x;
        direction[(axis + 2) % 3] = point.y;
        Vec3d end = eye.add(new Vec3d(direction[0], direction[1], direction[2]).normalize().multiply(reach));
        if (!finite(end) || !intersects(received, eye, end) || !intersects(projected, eye, end)) return null;
        return end;
    }

    private static boolean intersects(Box box, Vec3d eye, Vec3d end) {
        return box.contains(eye) || box.raycast(eye, end).isPresent();
    }

    private static boolean valid(Box box) {
        return finite(new Vec3d(box.minX, box.minY, box.minZ)) && finite(new Vec3d(box.maxX, box.maxY, box.maxZ))
                && box.getLengthX() > 0 && box.getLengthY() > 0 && box.getLengthZ() > 0;
    }

    private static boolean finite(Vec3d vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private static List<Vec3d> silhouette(Vec3d eye, Box box, int axis, double sign) {
        List<Vec3d> points = new ArrayList<>(8);
        for (int corner = 0; corner < 8; corner++) {
            double[] relative = {(corner & 1) == 0 ? box.minX - eye.x : box.maxX - eye.x,
                    (corner & 2) == 0 ? box.minY - eye.y : box.maxY - eye.y,
                    (corner & 4) == 0 ? box.minZ - eye.z : box.maxZ - eye.z};
            double depth = sign * relative[axis];
            points.add(new Vec3d(relative[(axis + 1) % 3] / depth, relative[(axis + 2) % 3] / depth, 0));
        }
        points.sort(Comparator.comparingDouble((Vec3d p) -> p.x).thenComparingDouble(p -> p.y));
        List<Vec3d> hull = new ArrayList<>();
        for (Vec3d point : points) appendHull(hull, point, 0);
        int lower = hull.size();
        for (int i = points.size() - 2; i >= 0; i--) appendHull(hull, points.get(i), lower - 1);
        hull.removeLast();
        return hull;
    }

    private static void appendHull(List<Vec3d> hull, Vec3d point, int start) {
        while (hull.size() - start >= 2 && cross(hull.get(hull.size() - 2), hull.getLast(), point) <= 0) hull.removeLast();
        hull.add(point);
    }

    private static double cross(Vec3d a, Vec3d b, Vec3d point) {
        return (b.x - a.x) * (point.y - a.y) - (b.y - a.y) * (point.x - a.x);
    }
}
