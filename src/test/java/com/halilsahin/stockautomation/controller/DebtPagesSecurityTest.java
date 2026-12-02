package com.halilsahin.stockautomation.controller;

import com.halilsahin.stockautomation.entity.Customer;
import com.halilsahin.stockautomation.entity.Debt;
import com.halilsahin.stockautomation.enums.DebtDirection;
import com.halilsahin.stockautomation.enums.DebtType;
import com.halilsahin.stockautomation.service.CustomerService;
import com.halilsahin.stockautomation.service.DebtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class DebtPagesSecurityTest {

    @Autowired MockMvc mvc;
    @Autowired DebtService debtService;
    @Autowired CustomerService customerService;

    // spring-security-test yok: gerçek form login + sayfadaki CSRF token ile oturum açılır
    private String csrfFrom(String url, MockHttpSession session) throws Exception {
        String html = mvc.perform(get(url).session(session)).andReturn().getResponse().getContentAsString();
        Matcher m = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(html);
        if (!m.find()) throw new AssertionError("CSRF token yok: " + url);
        return m.group(1);
    }

    private MockHttpSession login() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String token = csrfFrom("/login", session);
        MockHttpSession auth = (MockHttpSession) mvc.perform(post("/login").session(session)
                        .param("username", "test").param("password", "test").param("_csrf", token))
                .andExpect(redirectedUrl("/"))
                .andReturn().getRequest().getSession();
        return auth;
    }

    @Test
    void uploadedImagesAreNotPublicButLogoIs() throws Exception {
        mvc.perform(get("/images/1739244295019_fatura.pdf")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/images/splash.png")).andExpect(status().isOk());
    }

    @Test
    void uploadedImagesAreNotServedStaticallyEvenWhenLoggedIn() throws Exception {
        MockHttpSession s = login();
        mvc.perform(get("/images/1739244295019_fatura.pdf").session(s)).andExpect(status().isForbidden());
    }

    @Test
    void logoutIsPostFromNavbar() throws Exception {
        MockHttpSession s = login();
        String token = csrfFrom("/customers/add", s);
        String html = mvc.perform(get("/customers/add").session(s)).andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(html.contains("action=\"/logout\" method=\"post\""));
        mvc.perform(post("/logout").session(s).param("_csrf", token)).andExpect(redirectedUrl("/login"));
    }

    @Test
    void debtPagesRender() throws Exception {
        MockHttpSession s = login();
        Customer c = new Customer();
        c.setFirstName("Ali");
        c.setLastName("Veli");
        c = customerService.save(c);
        Debt d = new Debt();
        d.setCustomer(c);
        d.setAmount(new BigDecimal("100"));
        d.setDirection(DebtDirection.RECEIVABLE);
        d.setDebtType(DebtType.CASH);
        d.setDueDate(LocalDateTime.now().plusDays(3));
        d.setInstallments(debtService.createInstallments(d, 2));
        d = debtService.addDebt(d);
        String t = csrfFrom("/customers/add", s);

        mvc.perform(post("/debts/pay/" + d.getId()).session(s).param("_csrf", t)
                        .param("paymentMethod", "CASH").param("amount", "-5"))
                .andExpect(redirectedUrl("/debts/payment/" + d.getId()))
                .andExpect(flash().attributeExists("error"));
        mvc.perform(post("/debts/pay-installment/" + d.getInstallments().get(0).getId()).session(s).param("_csrf", t))
                .andExpect(redirectedUrl("/debts/payment/" + d.getId()));

        mvc.perform(get("/debts").session(s)).andExpect(status().isOk());
        mvc.perform(get("/debts/payment/" + d.getId()).session(s)).andExpect(status().isOk());
        mvc.perform(get("/debts/detail/" + d.getId()).session(s)).andExpect(status().isOk());
        mvc.perform(get("/debts/edit/" + d.getId()).session(s)).andExpect(status().isOk());
        mvc.perform(get("/transactions").session(s)).andExpect(status().isOk());
        mvc.perform(get("/statistics").session(s)).andExpect(status().isOk());
        mvc.perform(get("/customers/edit/" + c.getId()).session(s)).andExpect(status().isOk());
        mvc.perform(post("/customers/edit/" + c.getId()).session(s).param("_csrf", t)
                        .param("firstName", "Ali").param("lastName", "Yılmaz"))
                .andExpect(redirectedUrl("/customers/detail/" + c.getId()));
        mvc.perform(get("/customers/detail/" + c.getId()).session(s)).andExpect(status().isOk());
    }
}
