package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.*;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.TransactionType;
import com.halilsahin.stockautomation.repository.ProductRepository;
import com.halilsahin.stockautomation.repository.TransactionRepository;
import com.halilsahin.stockautomation.service.CustomerService;
import com.halilsahin.stockautomation.service.DebtService;
import com.halilsahin.stockautomation.service.SaleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Every page renders without a template error, and uses the shared design system
 * (fragments/head.html: viewport meta + /css/app.css) so it is responsive.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AllPagesRenderTest {

    @Autowired MockMvc mvc;
    @Autowired CustomerService customerService;
    @Autowired DebtService debtService;
    @Autowired SaleService saleService;
    @Autowired ProductRepository productRepository;
    @Autowired TransactionRepository transactionRepository;

    private MockHttpSession session;
    private List<String> pages;

    private String csrfFrom(String url, MockHttpSession s) throws Exception {
        String html = mvc.perform(get(url).session(s)).andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(html);
        if (!m.find()) throw new AssertionError("CSRF token yok: " + url);
        return m.group(1);
    }

    @BeforeEach
    void setUp() throws Exception {
        MockHttpSession anon = new MockHttpSession();
        String token = csrfFrom("/login", anon);
        session = (MockHttpSession) mvc.perform(post("/login").session(anon)
                .param("username", "test").param("password", "test").param("_csrf", token))
                .andReturn().getRequest().getSession();

        Product p = new Product();
        p.setBarcode("2000000099991");
        p.setName("RENDER TEST URUN");
        p.setStock(20);
        p.setPrice(new BigDecimal("12.50"));
        p.setPurchasePrice(new BigDecimal("8.00"));
        p = productRepository.save(p);
        Transaction stockIn = Transaction.createStockTransaction(p, 20, new BigDecimal("160.00"));
        stockIn.setDescription("render stok girişi");
        transactionRepository.save(stockIn);

        Customer c = new Customer();
        c.setFirstName("Render");
        c.setLastName("Musteri");
        c.setPhoneNumber("05550000000");
        c = customerService.save(c);

        Debt receivable = debtService.addOpenDebt(c.getId(), DebtDirection.RECEIVABLE, new BigDecimal("90.00"), "2 bardak", LocalDate.now().plusDays(5));
        debtService.addOpenDebt(c.getId(), DebtDirection.PAYABLE, new BigDecimal("40.00"), "Fatura 1", null);

        List<SaleItem> cart = new ArrayList<>();
        cart.add(saleService.addItemToSale(p.getBarcode(), 2, cart));
        Sale sale = saleService.completeSale(cart, BigDecimal.ZERO);

        pages = List.of(
                "/sales", "/sales/detail/" + sale.getId(),
                "/products", "/products/search?keyword=RENDER", "/products/edit/" + p.getId(), "/products/detail/" + p.getId(),
                "/stock-report", "/transactions", "/transactions/detail/" + stockIn.getId(), "/statistics",
                "/customers", "/customers/add", "/customers/detail/" + c.getId(), "/customers/edit/" + c.getId(),
                "/debts", "/debts/suppliers", "/debts/customer/" + c.getId(), "/debts/suppliers/" + c.getId(),
                "/debts/all", "/debts/filter", "/debts/payment/" + receivable.getId(),
                "/debts/edit/" + receivable.getId(), "/debts/detail/" + receivable.getId());
    }

    private MockHttpServletResponse open(String url) throws Exception {
        return mvc.perform(get(url).session(session)).andReturn().getResponse();
    }

    @Test
    void everyPageRenders() throws Exception {
        List<String> broken = new ArrayList<>();
        for (String url : pages) {
            MockHttpServletResponse r = open(url);
            boolean redirectedToError = r.getRedirectedUrl() != null && r.getRedirectedUrl().contains("error");
            if (r.getStatus() >= 400 || redirectedToError || r.getContentAsString().contains("Bir hata oluştu")) {
                broken.add(url + " -> " + r.getStatus());
            }
        }
        assertTrue(broken.isEmpty(), "Pages failing to render: " + broken);
    }

    @Test
    void everyPageUsesSharedResponsiveHead() throws Exception {
        List<String> missing = new ArrayList<>();
        for (String url : pages) {
            MockHttpServletResponse r = open(url);
            if (r.getStatus() != 200) continue; // redirects are checked by everyPageRenders
            String html = r.getContentAsString();
            if (!html.contains("name=\"viewport\"") || !html.contains("/css/app.css")) {
                missing.add(url);
            }
        }
        String login = mvc.perform(get("/login")).andReturn().getResponse().getContentAsString();
        if (!login.contains("/css/app.css")) missing.add("/login");
        assertTrue(missing.isEmpty(), "Pages without fragments/head.html: " + missing);
    }
}
