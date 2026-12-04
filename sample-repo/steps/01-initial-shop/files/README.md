# ShopApp (GraphImpact sample repository)

A small, framework-free Java 17 order/checkout application with JUnit 5 tests. Its Git history is
designed to exercise GraphImpact: overloaded methods, interface dispatch (PaymentGateway,
DiscountPolicy, OrderRepository), a renamed file, a deleted method, field changes and
several bug-fixing commits.

Build and test: `mvn test` (JaCoCo report in target/site/jacoco/jacoco.xml).
