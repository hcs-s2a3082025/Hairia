package jp.hairia;

import jp.hairia.auth.controller.AuthController;
import jp.hairia.auth.service.AuthService;
import jp.hairia.chat.controller.ChatController;
import jp.hairia.chat.service.ChatService;
import jp.hairia.chart.controller.ChartController;
import jp.hairia.chart.service.ChartService;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.counseling.controller.CounselingController;
import jp.hairia.counseling.service.ColorAnalysisService;
import jp.hairia.counseling.service.CounselingService;
import jp.hairia.counseling.service.HairAnalysisService;
import jp.hairia.customer.controller.ProfileController;
import jp.hairia.customer.controller.TreatmentHistoryController;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.customer.service.TreatmentHistoryService;
import jp.hairia.notification.controller.NotificationController;
import jp.hairia.notification.service.NotificationService;
import jp.hairia.product.controller.ProductController;
import jp.hairia.product.service.ProductService;
import jp.hairia.reservation.controller.ReservationController;
import jp.hairia.reservation.service.ReservationService;
import jp.hairia.roadmap.controller.RoadmapController;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.salon.controller.SalonController;
import jp.hairia.salon.service.SalonService;
import jp.hairia.system.controller.AuditController;
import jp.hairia.system.controller.HealthController;
import jp.hairia.system.dto.HealthResponse;
import jp.hairia.system.service.AuditService;
import jp.hairia.system.service.HealthService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ControllerCoverageTest {
    private static final CurrentUser USER = new CurrentUser(10, "HAIRDRESSER", 20);
    private static final Map<String, Object> BODY = Map.of("name", "test");

    @Test
    void auditController_routesByUserType() {
        AuditService service = mock(AuditService.class);
        AuditController controller = new AuditController(service);
        List<String> hairdresserLogs = List.of("hairdresser");
        CurrentUser salon = new CurrentUser(11, "SALON", 30);
        List<String> salonLogs = List.of("salon");
        when(service.recent(USER.userId())).thenReturn(hairdresserLogs);
        when(service.recentForSalon(salon)).thenReturn(salonLogs);

        assertSame(hairdresserLogs, controller.recent(USER));
        assertSame(salonLogs, controller.recent(salon));
        assertEquals(List.of(), controller.recent(new CurrentUser(12, "CUSTOMER", 40)));
        verify(service).recent(USER.userId());
        verify(service).recentForSalon(salon);
    }

    @Test
    void healthController_returnsServiceResponse() {
        HealthService service = mock(HealthService.class);
        HealthController controller = new HealthController(service);
        HealthResponse response = new HealthResponse("ok");
        when(service.getHealth()).thenReturn(response);

        assertSame(response, controller.getHealth());
        verify(service).getHealth();
    }

    @Test
    void reservationController_delegatesAllOperations() {
        ReservationService service = mock(ReservationService.class);
        ReservationController controller = new ReservationController(service);
        List<Map<String, Object>> reservations = List.of(Map.of("id", 1));
        when(service.list(USER)).thenReturn(reservations);

        assertSame(reservations, controller.list(USER));
        controller.create(USER, BODY);
        controller.cancel(USER, 7);

        verify(service).list(USER);
        verify(service).create(USER, BODY);
        verify(service).cancel(USER, 7);
    }

    @Test
    void roadmapController_delegatesAllOperations() {
        RoadmapService service = mock(RoadmapService.class);
        RoadmapController controller = new RoadmapController(service);
        Map<String, Object> roadmap = Map.of("steps", List.of());
        List<Map<String, Object>> steps = List.of(Map.of("title", "step"));
        when(service.list(USER)).thenReturn(roadmap);

        assertSame(roadmap, controller.list(USER));
        controller.share(USER, 31);
        controller.steps(USER, 31, steps);

        verify(service).list(USER);
        verify(service).share(USER, 31);
        verify(service).updateSteps(USER, 31, steps);
    }

    @Test
    void notificationController_delegatesBothOperations() {
        NotificationService service = mock(NotificationService.class);
        NotificationController controller = new NotificationController(service);
        List<Map<String, Object>> notifications = List.of(Map.of("id", 1));
        when(service.list(USER.userId())).thenReturn(notifications);

        assertSame(notifications, controller.list(USER));
        controller.readAll(USER);

        verify(service).list(USER.userId());
        verify(service).readAll(USER.userId());
    }

    @Test
    void salonController_delegatesAllOperations() {
        SalonService service = mock(SalonService.class);
        SalonController controller = new SalonController(service);
        List<Map<String, Object>> salons = List.of(Map.of("id", 1));
        List<Map<String, Object>> stylists = List.of(Map.of("id", 2));
        List<Map<String, Object>> customers = List.of(Map.of("id", 3));
        when(service.salons()).thenReturn(salons);
        when(service.stylists(USER)).thenReturn(stylists);
        when(service.customers(USER)).thenReturn(customers);

        assertSame(salons, controller.salons());
        assertSame(stylists, controller.stylists(USER));
        assertSame(customers, controller.customers(USER));
        controller.add(USER, BODY);
        controller.remove(USER, 9);

        verify(service).addStylist(USER, BODY);
        verify(service).removeStylist(USER, 9);
    }

    @Test
    void profileController_delegatesAndShapesResponses() {
        ProfileService service = mock(ProfileService.class);
        ProfileController controller = new ProfileController(service);
        Map<String, Object> profile = Map.of("id", 1);
        List<Map<String, Object>> customers = List.of(Map.of("id", 2));
        Map<String, Object> hairdresser = Map.of("id", 3, "name", "stylist");
        when(service.me(USER)).thenReturn(profile);
        when(service.customers(USER)).thenReturn(customers);
        when(service.hairdressers(USER)).thenReturn(List.of(hairdresser));
        when(service.createQr(USER)).thenReturn("qr-token");

        assertSame(profile, controller.me(USER));
        controller.updateMe(USER, BODY);
        assertSame(customers, controller.customers(USER));
        assertEquals(Map.of("3", hairdresser), controller.hairdressers(USER));
        assertEquals(Map.of("token", "qr-token", "expiresIn", 600), controller.createQr(USER));
        controller.redeem(USER, Map.of("token", "redeem-token"));
        controller.endLink(USER, 4);
        controller.withdraw(USER);

        verify(service).updateMe(USER, BODY);
        verify(service).redeemQr(USER, "redeem-token");
        verify(service).endLink(USER, 4);
        verify(service).withdraw(USER);
    }

    @Test
    void treatmentHistoryController_delegatesAndWrapsCreatedId() {
        TreatmentHistoryService service = mock(TreatmentHistoryService.class);
        TreatmentHistoryController controller = new TreatmentHistoryController(service);
        List<Map<String, Object>> histories = List.of(Map.of("id", 5));
        Map<String, Object> body = Map.of("type", "COLOR");
        when(service.list(USER, 6)).thenReturn(histories);
        when(service.create(USER, 6, body)).thenReturn(7L);

        assertSame(histories, controller.list(USER, 6));
        assertEquals(Map.of("id", 7L), controller.create(USER, 6, body));
        controller.delete(USER, 8);

        verify(service).delete(USER, 8);
    }

    @Test
    void authController_delegatesAllOperations() {
        AuthService service = mock(AuthService.class);
        AuthController controller = new AuthController(service);
        Map<String, Object> body = Map.of("email", "user@example.test");
        Map<String, Object> response = Map.of("token", "token");
        when(service.signup(body)).thenReturn(response);
        when(service.login(body)).thenReturn(response);
        when(service.requestReset(body)).thenReturn(response);

        assertSame(response, controller.signup(body));
        assertSame(response, controller.login(body));
        controller.logout("Bearer token");
        assertSame(response, controller.requestReset(body));
        controller.confirmReset(body);

        verify(service).logout("Bearer token");
        verify(service).confirmReset(body);
    }

    @Test
    void chatController_delegatesAllOperations() {
        ChatService service = mock(ChatService.class);
        ChatController controller = new ChatController(service);
        List<Map<String, Object>> messages = List.of(Map.of("id", 1));
        Map<String, Object> body = Map.of("withId", 42L);
        when(service.messages(USER)).thenReturn(messages);

        assertSame(messages, controller.messages(USER));
        controller.send(USER, BODY);
        controller.read(USER, body);

        verify(service).send(USER, BODY);
        verify(service).read(USER, 42L);
    }

    @Test
    void counselingController_delegatesAllAnalyses() {
        CounselingService counseling = mock(CounselingService.class);
        HairAnalysisService hair = mock(HairAnalysisService.class);
        ColorAnalysisService color = mock(ColorAnalysisService.class);
        CounselingController controller = new CounselingController(counseling, hair, color);
        Map<String, Object> result = Map.of("result", "ok");
        when(counseling.analyze(USER, BODY)).thenReturn(result);
        when(hair.describePhoto(USER, BODY)).thenReturn(result);
        when(hair.analyze(USER, BODY)).thenReturn(result);
        when(color.analyze(USER, BODY)).thenReturn(result);

        assertSame(result, controller.analyze(USER, BODY));
        assertSame(result, controller.photo(USER, BODY));
        assertSame(result, controller.hairAnalysis(USER, BODY));
        assertSame(result, controller.colorAnalysis(USER, BODY));
    }

    @Test
    void chartController_delegatesAllOperations() {
        ChartService service = mock(ChartService.class);
        ChartController controller = new ChartController(service);
        List<Map<String, Object>> charts = List.of(Map.of("id", 1));
        Map<String, Object> chart = Map.of("id", 2);
        List<Map<String, Object>> mixtures = List.of(Map.of("productId", 3));
        when(service.list(USER)).thenReturn(charts);
        when(service.create(USER, BODY)).thenReturn(chart);

        assertSame(charts, controller.list(USER));
        assertSame(chart, controller.create(USER, BODY));
        controller.update(USER, 2, BODY);
        controller.advance(USER, 2);
        controller.share(USER, 2);
        controller.mixtures(USER, 2, mixtures);

        verify(service).update(USER, 2, BODY);
        verify(service).advance(USER, 2);
        verify(service).share(USER, 2);
        verify(service).saveMixtures(USER, 2, mixtures);
    }

    @Test
    void productController_delegatesBothOperations() {
        ProductService service = mock(ProductService.class);
        ProductController controller = new ProductController(service);
        List<Map<String, Object>> products = List.of(Map.of("id", 1));
        Map<String, Object> product = Map.of("id", 2);
        when(service.list()).thenReturn(products);
        when(service.add(USER, BODY)).thenReturn(product);

        assertSame(products, controller.list());
        assertSame(product, controller.add(USER, BODY));
    }
}
