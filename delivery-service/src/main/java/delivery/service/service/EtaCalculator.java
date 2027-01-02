package delivery.service.service;

public interface EtaCalculator {

    double distanceKm(double lat1, double lng1, double lat2, double lng2);

    int estimateMinutes(double distanceKm);
}
