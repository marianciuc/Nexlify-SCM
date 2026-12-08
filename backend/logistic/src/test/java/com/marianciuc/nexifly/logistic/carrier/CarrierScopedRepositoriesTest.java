package com.marianciuc.nexifly.logistic.carrier;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.repository.Repository;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Review focus 1 (WS-6): a repository of a carrier-owned entity offers no finder that ignores the carrier. Every
 * declared {@code find/exists/count/delete} method contains {@code CarrierCompanyId} or is listed below with the reason
 * it is safe without it. Plain JUnit (no ArchUnit freeze store).
 */
class CarrierScopedRepositoriesTest {

    private static final Pattern FINDER = Pattern.compile("^(find|exists|count|delete|read|get|query)[A-Z].*");

    /** {@code Repository.method} to the reason it needs no carrier. Inherited {@code findById} goes through CarrierGuard. */
    private static final Map<String, String> EXCEPTIONS = Map.ofEntries(
            Map.entry("DriverRepository.findByUserId",
                    "the user id comes from the token and is globally unique; never typed by a person"),
            Map.entry("ShipmentRepository.findByOrderIdAndWarehouseId",
                    "natural key of the CreateShipments command; the listener derives the carrier from the row"),
            Map.entry("ShipmentRepository.findBySalesOrderId",
                    "natural key of the direct-delivery commands; a sales order is unique per DIRECT shipment"),
            Map.entry("ShipmentRepository.findByOrderIdOrderByCreatedAt",
                    "tracking reads the shipments of an order and then checks the caller is a party or the carrier"),
            Map.entry("ShipmentRepository.findByIdIn", "ids of a proof-of-delivery batch, checked against parties after reading"),
            Map.entry("ShipmentRepository.findByTripId", "children of a trip that was loaded through a scoped lookup"),
            Map.entry("ShipmentRepository.findFirstByDropoffLocationIdOrderByCreatedAtDesc",
                    "location id from the buyer's own checkout; read-only hint for an address"),
            Map.entry("ShipmentRepository.findFirstByBuyerCompanyIdOrderByCreatedAtDesc",
                    "buyer company id comes from the caller's tenant; read-only hint for an address"),
            Map.entry("TripRepository.findByRunIdOrderByRouteSlot", "run id of a run that was loaded through a scoped lookup"),
            Map.entry("TripRepository.findByDriverIdAndTripDateAndStatusInOrderByStartTime",
                    "driver id is the caller's own profile (a profile belongs to exactly one carrier)"),
            Map.entry("TripRepository.findByVehicleIdOrderByTripDateDesc", "vehicle id of a vehicle loaded through a scoped lookup"),
            Map.entry("TransportDocumentRepository.findByTripIdOrderByCreatedAt", "children of a trip loaded through a scoped lookup"),
            Map.entry("TransportDocumentRepository.findByTripIdInOrderByCreatedAt", "children of trips loaded through a scoped lookup"),
            Map.entry("TransportDocumentRepository.findByTripIdAndKind", "children of a trip loaded through a scoped lookup"),
            Map.entry("DockSlotRepository.findByWarehouseOwnerIdAndSlotDateOrderByStartAt",
                    "the warehouse owner (token tenant) sees the slots of its own warehouse whichever carrier loads there"),
            Map.entry("DockSlotRepository.findByWarehouseOwnerIdAndSlotDateGreaterThanEqualOrderBySlotDateAscStartAtAsc",
                    "the warehouse owner (token tenant) sees the slots of its own warehouse whichever carrier loads there"),
            Map.entry("DockSlotRepository.findByTripId", "children of a trip loaded through a scoped lookup"));

    @Test
    @DisplayName("everyCarrierEntityFinderIsScoped")
    void everyCarrierEntityFinderIsScoped() {
        List<String> unscoped = new ArrayList<>();
        for (Class<?> repo : carrierRepositories()) {
            for (Method m : repo.getDeclaredMethods()) {
                String key = repo.getSimpleName() + "." + m.getName();
                if (FINDER.matcher(m.getName()).matches() && !m.getName().contains("CarrierCompanyId")
                        && !EXCEPTIONS.containsKey(key)) {
                    unscoped.add(key);
                }
            }
        }
        assertThat(unscoped).as("finders of carrier-owned entities without CarrierCompanyId and without an exception").isEmpty();
    }

    @Test
    @DisplayName("exceptionListHasNoStaleEntries")
    void exceptionListHasNoStaleEntries() {
        Map<String, Class<?>> declared = new TreeMap<>();
        carrierRepositories().forEach(repo -> {
            for (Method m : repo.getDeclaredMethods()) {
                declared.put(repo.getSimpleName() + "." + m.getName(), repo);
            }
        });
        assertThat(EXCEPTIONS.keySet()).as("exception entries that name no declared method").allSatisfy(
                key -> assertThat(declared).containsKey(key));
        assertThat(EXCEPTIONS.values()).allSatisfy(reason -> assertThat(reason).isNotBlank());
        EXCEPTIONS.keySet().forEach(key -> assertThat(key.contains("CarrierCompanyId"))
                .as("%s is scoped and needs no exception", key).isFalse());
    }

    @Test
    @DisplayName("the unscoped human-key finders are gone")
    void humanKeyFindersRemoved() {
        List<String> names = new ArrayList<>();
        carrierRepositories().forEach(repo -> {
            for (Method m : repo.getDeclaredMethods()) {
                names.add(repo.getSimpleName() + "." + m.getName());
            }
        });
        assertThat(names).doesNotContain("VehicleRepository.findByPlate", "VehicleRepository.findBySlug",
                "DriverRepository.findBySlug", "DriverRepository.findByEmailIgnoreCase",
                "TripRepository.findByNumber", "ShipmentRepository.findByNumber", "TransportDocumentRepository.findByNumber");
        assertThat(names).contains("VehicleRepository.findByCarrierCompanyIdAndPlate",
                "VehicleRepository.findByCarrierCompanyIdAndSlug", "DriverRepository.findByCarrierCompanyIdAndSlug",
                "DriverRepository.findByCarrierCompanyIdAndEmailIgnoreCase", "TripRepository.findByCarrierCompanyIdAndNumber",
                "ShipmentRepository.findByCarrierCompanyIdAndNumber", "TransportDocumentRepository.findByCarrierCompanyIdAndNumber");
    }

    private static List<Class<?>> carrierRepositories() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return beanDefinition.getMetadata().isInterface();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(Repository.class));
        List<Class<?>> result = new ArrayList<>();
        for (BeanDefinition def : scanner.findCandidateComponents("com.marianciuc.nexifly.logistic.domain.repo")) {
            Class<?> repo = load(def.getBeanClassName());
            Class<?> entity = entityOf(repo);
            if (entity != null && hasCarrierField(entity)) {
                result.add(repo);
            }
        }
        assertThat(result).as("repositories of carrier-owned entities found").hasSizeGreaterThanOrEqualTo(8);
        return result;
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Class<?> entityOf(Class<?> repo) {
        for (var type : repo.getGenericInterfaces()) {
            if (type instanceof ParameterizedType p && p.getActualTypeArguments()[0] instanceof Class<?> c) {
                return c;
            }
        }
        return null;
    }

    private static boolean hasCarrierField(Class<?> entity) {
        try {
            entity.getDeclaredField("carrierCompanyId");
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        }
    }
}
