package com.whattocook.price.client;

/**
 * 네이버 쇼핑 검색 결과 상품 하나. title에는 검색어 강조용 &lt;b&gt; 태그가 들어 있다.
 * productType 1~3은 일반 상품이고, 4~12는 중고·단종·판매예정이다.
 * https://developers.naver.com/docs/serviceapi/search/shopping/shopping.md
 */
public record NaverShoppingItem(String title, String lprice, String category1, String category2,
                                String category3, String category4, String productType) {
}
