package com.tradesim.pojo;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import static com.tradesim.enums.ErrorCode.*;
import static com.tradesim.order.service.OrderRules.*;

public record PortfolioQuery(int page, int size, Long security) {
    public static PortfolioQuery parse(HttpServletRequest req, Set<String> allowed) {
        req.getParameterMap().forEach((key,v) -> check(allowed.contains(key) && v.length==1, VALIDATION_FAILED));
        String security = req.getParameter("securityId");
        return new PortfolioQuery(number(req,"page",1,Integer.MAX_VALUE),number(req,"pageSize",20,100),
                security==null ? null : id(security,VALIDATION_FAILED));
    }

    private static int number(HttpServletRequest req,String name,int fallback,int max) {
        String value=req.getParameter(name);
        if (value==null) return fallback;
        long n=id(value,VALIDATION_FAILED);
        check(n<=max,VALIDATION_FAILED);
        return (int)n;
    }

    public static <T> Page<T> fetch(int page,int size,Supplier<List<T>> query) {
        return fetch(page,size,true,query);
    }

    public static <T> Page<T> fetch(int page,int size,boolean count,Supplier<List<T>> query) {
        try {
            Page<T> p=PageHelper.startPage(page,size,count,false,false);
            p.disableAsyncCount();
            long offset=(page-1L)*size;
            p.setStartRow(offset);
            p.setEndRow(offset+size);
            check(query.get()==p,INTERNAL_SERVER_ERROR);
            return p;
        } finally {
            PageHelper.clearPage();
        }
    }
}
