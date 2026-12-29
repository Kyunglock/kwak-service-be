package com.investment.portal.domain.repository.stock;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/** 사용자가 확인해 준 종목 별칭(tbl_stock_alias). */
@Mapper
public interface StockAliasMapper {

    Optional<String> findStockCd(@Param("ownerId") String ownerId, @Param("alias") String alias);

    int upsert(@Param("ownerId") String ownerId, @Param("alias") String alias,
               @Param("stockCd") String stockCd, @Param("source") String source);
}
