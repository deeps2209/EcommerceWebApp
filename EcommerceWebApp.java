import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class EcommerceWebApp {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");

    // 1. OOP Abstract Base Class: Product
    static abstract class Product {
        private final String productId;
        private final String name;
        private final String category;
        private final double price;
        protected int stock;

        public Product(String productId, String name, String category, double price, int stock) {
            this.productId = productId.toUpperCase();
            this.name = name;
            this.category = category;
            this.price = price;
            this.stock = stock;
        }

        public String getProductId() { return productId; }
        public String getName() { return name; }
        public String getCategory() { return category; }
        public double getPrice() { return price; }
        public int getStock() { return stock; }

        public abstract String getType();
        public abstract double calculateShipping(int quantity);
        public abstract String getFulfillmentInfo();
        public abstract void reserveStock(int quantity);
        public abstract void releaseStock(int quantity);

        public String toJson() {
            return String.format(
                "{\"productId\":\"%s\",\"name\":\"%s\",\"category\":\"%s\",\"type\":\"%s\",\"price\":%.2f,\"stock\":%d,\"fulfillment\":\"%s\"}",
                escape(productId), escape(name), escape(category), escape(getType()), price, stock, escape(getFulfillmentInfo())
            );
        }
    }

    // 2A. OOP Subclass: Physical Product (Inventory-Tracked + Shipping)
    static class PhysicalProduct extends Product {
        private final double weightKg;

        public PhysicalProduct(String productId, String name, String category, double price, int stock, double weightKg) {
            super(productId, name, category, price, stock);
            this.weightKg = weightKg;
        }

        @Override
        public String getType() { return "Physical"; }

        @Override
        public double calculateShipping(int quantity) {
            double subtotal = getPrice() * quantity;
            if (subtotal >= 1000.0) return 0.0; // Free shipping above Rs. 1,000
            return 40.0 + (weightKg * quantity * 15.0);
        }

        @Override
        public String getFulfillmentInfo() {
            return String.format("Standard Courier (%.1f kg) • Free shipping >= Rs. 1,000", weightKg);
        }

        @Override
        public synchronized void reserveStock(int quantity) {
            if (quantity <= 0) throw new IllegalArgumentException("Quantity must be at least 1.");
            if (this.stock < quantity) {
                throw new IllegalArgumentException("Insufficient stock for " + getName() + " (Available: " + this.stock + ")");
            }
            this.stock -= quantity;
        }

        @Override
        public synchronized void releaseStock(int quantity) {
            this.stock += quantity;
        }
    }

    // 2B. OOP Subclass: Digital Product (Instant Delivery + Zero Shipping)
    static class DigitalProduct extends Product {
        private final String licenseType;

        public DigitalProduct(String productId, String name, String category, double price, String licenseType) {
            super(productId, name, category, price, 9999);
            this.licenseType = licenseType;
        }

        @Override
        public String getType() { return "Digital"; }

        @Override
        public double calculateShipping(int quantity) { return 0.0; }

        @Override
        public String getFulfillmentInfo() {
            return "Instant Cloud Delivery (" + licenseType + ")";
        }

        @Override
        public void reserveStock(int quantity) {
            if (quantity <= 0) throw new IllegalArgumentException("Quantity must be at least 1.");
        }

        @Override
        public void releaseStock(int quantity) {
            // Digital licenses do not deplete physical inventory
        }
    }

    // 3. OOP Order Model (Composition with Product)
    static class Order {
        private final String orderId;
        private final String customerName;
        private final String productId;
        private final String productName;
        private final int quantity;
        private final double itemTotal;
        private final double shippingFee;
        private final double grandTotal;
        private String status; // PLACED, SHIPPED, DELIVERED, CANCELLED
        private final String createdAt;

        public Order(String orderId, String customerName, Product product, int quantity) {
            this.orderId = orderId;
            this.customerName = customerName;
            this.productId = product.getProductId();
            this.productName = product.getName();
            this.quantity = quantity;
            this.itemTotal = product.getPrice() * quantity;
            this.shippingFee = product.calculateShipping(quantity);
            this.grandTotal = this.itemTotal + this.shippingFee;
            this.status = "PLACED";
            this.createdAt = LocalDateTime.now().format(TIME_FMT);
        }

        public String getOrderId() { return orderId; }
        public String getProductId() { return productId; }
        public int getQuantity() { return quantity; }
        public String getStatus() { return status; }
        public double getGrandTotal() { return grandTotal; }

        public void setStatus(String status) { this.status = status; }

        public String toJson() {
            return String.format(
                "{\"orderId\":\"%s\",\"customerName\":\"%s\",\"productId\":\"%s\",\"productName\":\"%s\",\"quantity\":%d,\"itemTotal\":%.2f,\"shippingFee\":%.2f,\"grandTotal\":%.2f,\"status\":\"%s\",\"createdAt\":\"%s\"}",
                escape(orderId), escape(customerName), escape(productId), escape(productName),
                quantity, itemTotal, shippingFee, grandTotal, escape(status), escape(createdAt)
            );
        }
    }

    // 4. OOP Catalog & Order Service
    static class StoreService {
        private final Map<String, Product> products = new ConcurrentHashMap<>();
        private final List<Order> orders = new CopyOnWriteArrayList<>();
        private final AtomicInteger orderSeq = new AtomicInteger(9001);

        public StoreService() {
            // Seed initial catalog
            addProduct(new PhysicalProduct("PRD101", "Mechanical Keyboard RGB", "Electronics", 3499.00, 15, 1.2));
            addProduct(new PhysicalProduct("PRD102", "USB-C Fast Charger 65W", "Accessories", 899.00, 28, 0.3));
            addProduct(new DigitalProduct("PRD201", "Java System Design E-Book", "Books", 499.00, "Lifetime PDF/EPUB"));
            addProduct(new PhysicalProduct("PRD103", "Ergonomic Laptop Stand", "Workspace", 1299.00, 10, 1.5));
        }

        public void addProduct(Product p) {
            products.put(p.getProductId(), p);
        }

        public Collection<Product> getAllProducts() {
            return products.values();
        }

        public List<Order> getAllOrders() {
            List<Order> copy = new ArrayList<>(orders);
            Collections.reverse(copy);
            return copy;
        }

        public synchronized Order placeOrder(String customerName, String productId, int quantity) {
            if (customerName == null || customerName.isBlank()) {
                throw new IllegalArgumentException("Customer name is required.");
            }
            Product product = products.get(productId.toUpperCase());
            if (product == null) {
                throw new IllegalArgumentException("Product not found: " + productId);
            }
            product.reserveStock(quantity);
            String orderId = "ORD" + orderSeq.getAndIncrement();
            Order order = new Order(orderId, customerName, product, quantity);
            orders.add(order);
            return order;
        }

        public synchronized Order updateOrderStatus(String orderId, String newStatus) {
            for (Order o : orders) {
                if (o.getOrderId().equalsIgnoreCase(orderId)) {
                    String current = o.getStatus();
                    if ("CANCELLED".equals(current)) {
                        throw new IllegalArgumentException("Cancelled orders cannot be modified.");
                    }
                    if ("CANCELLED".equalsIgnoreCase(newStatus)) {
                        Product p = products.get(o.getProductId());
                        if (p != null) p.releaseStock(o.getQuantity());
                    }
                    o.setStatus(newStatus.toUpperCase());
                    return o;
                }
            }
            throw new IllegalArgumentException("Order not found: " + orderId);
        }
    }

    private static final StoreService store = new StoreService();

    // 5. Embedded HTTP Server & REST API
    public static void main(String[] args) throws IOException {
        int port = 8080;
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", exchange -> {
            if ("GET".equals(exchange.getRequestMethod())) {
                sendResponse(exchange, 200, "text/html; charset=UTF-8", getHtmlPage());
            } else {
                sendResponse(exchange, 405, "text/plain", "Method Not Allowed");
            }
        });

        server.createContext("/api/products", exchange -> {
            String method = exchange.getRequestMethod();
            if ("GET".equals(method)) {
                String json = store.getAllProducts().stream()
                        .map(Product::toJson)
                        .collect(Collectors.joining(",", "[", "]"));
                sendResponse(exchange, 200, "application/json", json);
            } else if ("POST".equals(method)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                try {
                    String id = extractJsonField(body, "productId");
                    String name = extractJsonField(body, "name");
                    String category = extractJsonField(body, "category");
                    String type = extractJsonField(body, "type");
                    double price = Double.parseDouble(extractJsonField(body, "price"));
                    int stock = Integer.parseInt(extractJsonField(body, "stock"));
                    double weight = Double.parseDouble(extractJsonField(body, "weight"));

                    if (id.isBlank() || name.isBlank() || price <= 0) {
                        throw new IllegalArgumentException("Valid Product ID, Name, and Price required.");
                    }
                    Product p = "Digital".equalsIgnoreCase(type)
                            ? new DigitalProduct(id, name, category, price, "Digital License")
                            : new PhysicalProduct(id, name, category, price, stock, Math.max(0.1, weight));
                    store.addProduct(p);
                    sendResponse(exchange, 201, "application/json", p.toJson());
                } catch (Exception e) {
                    sendResponse(exchange, 400, "application/json", "{\"error\":\"" + escape(e.getMessage()) + "\"}");
                }
            }
        });

        server.createContext("/api/orders", exchange -> {
            String method = exchange.getRequestMethod();
            if ("GET".equals(method)) {
                String json = store.getAllOrders().stream()
                        .map(Order::toJson)
                        .collect(Collectors.joining(",", "[", "]"));
                sendResponse(exchange, 200, "application/json", json);
            } else if ("POST".equals(method)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                try {
                    String customer = extractJsonField(body, "customerName");
                    String productId = extractJsonField(body, "productId");
                    int qty = Integer.parseInt(extractJsonField(body, "quantity"));
                    Order order = store.placeOrder(customer, productId, qty);
                    sendResponse(exchange, 201, "application/json", order.toJson());
                } catch (Exception e) {
                    sendResponse(exchange, 400, "application/json", "{\"error\":\"" + escape(e.getMessage()) + "\"}");
                }
            } else if ("PUT".equals(method)) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                try {
                    String orderId = extractJsonField(body, "orderId");
                    String status = extractJsonField(body, "status");
                    Order updated = store.updateOrderStatus(orderId, status);
                    sendResponse(exchange, 200, "application/json", updated.toJson());
                } catch (Exception e) {
                    sendResponse(exchange, 400, "application/json", "{\"error\":\"" + escape(e.getMessage()) + "\"}");
                }
            }
        });

        server.setExecutor(null);
        server.start();
        System.out.println("E-Commerce Server running at http://localhost:" + port);
    }

    private static void sendResponse(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String extractJsonField(String json, String key) {
        Pattern pattern = Pattern.compile("\"" + key + "\"\\s*:\\s*\"?([^\",}]+)\"?");
        Matcher matcher = pattern.matcher(json);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // 6. Storefront & Order Management Dashboard
    private static String getHtmlPage() {
        return """
        <!DOCTYPE html>
        <html lang="en">
        <head>
            <meta charset="UTF-8">
            <meta name="viewport" content="width=device-width, initial-scale=1.0">
            <title>E-Commerce Product & Order Management (Java OOP)</title>
            <style>
                body { font-family: 'Segoe UI', sans-serif; background: #f8fafc; margin: 0; padding: 24px; color: #0f172a; }
                .container { max-width: 1180px; margin: auto; }
                h2 { margin-top: 0; color: #0f766e; }
                .stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 14px; margin-bottom: 18px; }
                .stat { background: #fff; padding: 14px 18px; border-radius: 10px; border-left: 4px solid #0d9488; box-shadow: 0 2px 8px rgba(0,0,0,0.05); }
                .stat span { font-size: 12px; color: #64748b; text-transform: uppercase; }
                .stat h3 { margin: 4px 0 0; font-size: 22px; }
                .grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 18px; margin-bottom: 18px; }
                @media (max-width: 850px) { .grid-2 { grid-template-columns: 1fr; } }
                .card { background: #fff; padding: 20px; border-radius: 10px; box-shadow: 0 3px 10px rgba(0,0,0,0.06); margin-bottom: 18px; }
                .card h3 { margin-top: 0; font-size: 16px; color: #334155; border-bottom: 1px solid #e2e8f0; padding-bottom: 8px; }
                .form-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(135px, 1fr)); gap: 10px; margin-bottom: 10px; }
                input, select { padding: 9px; border: 1px solid #cbd5e1; border-radius: 6px; font-size: 13.5px; }
                button { padding: 9px 14px; border: none; border-radius: 6px; cursor: pointer; font-weight: 600; background: #0d9488; color: #fff; }
                button:hover { background: #0f766e; }
                .btn-sm { padding: 5px 9px; font-size: 12px; margin-right: 4px; }
                .btn-ship { background: #2563eb; }
                .btn-deliv { background: #16a34a; }
                .btn-cancel { background: #dc2626; }
                table { width: 100%; border-collapse: collapse; font-size: 13.5px; }
                th, td { text-align: left; padding: 10px 8px; border-bottom: 1px solid #e2e8f0; }
                th { background: #f1f5f9; color: #475569; }
                .badge { padding: 3px 8px; border-radius: 12px; font-size: 11.5px; font-weight: 700; }
                .PLACED { background: #fef3c7; color: #92400e; }
                .SHIPPED { background: #dbeafe; color: #1e40af; }
                .DELIVERED { background: #dcfce7; color: #166534; }
                .CANCELLED { background: #fee2e2; color: #991b1b; }
                .banner { padding: 10px 14px; border-radius: 6px; margin-bottom: 14px; display: none; font-weight: 600; font-size: 13.5px; }
            </style>
        </head>
        <body>
            <div class="container">
                <h2>E-Commerce Product & Order Management System</h2>
                <div id="banner" class="banner"></div>

                <div class="stats">
                    <div class="stat"><span>Catalog Products</span><h3 id="statProducts">0</h3></div>
                    <div class="stat"><span>Total Orders</span><h3 id="statOrders">0</h3></div>
                    <div class="stat"><span>Active Revenue</span><h3 id="statRevenue">Rs. 0</h3></div>
                </div>

                <div class="grid-2">
                    <div class="card">
                        <h3>Place Customer Order</h3>
                        <form id="orderForm">
                            <div class="form-row">
                                <input type="text" id="customerName" placeholder="Customer Name" required>
                                <select id="orderProductId" required></select>
                                <input type="number" id="orderQty" min="1" value="1" placeholder="Qty" required>
                                <button type="submit">Place Order</button>
                            </div>
                        </form>
                    </div>

                    <div class="card">
                        <h3>Add Product to Catalog</h3>
                        <form id="productForm">
                            <div class="form-row">
                                <input type="text" id="prodId" placeholder="ID (e.g., PRD104)" required>
                                <input type="text" id="prodName" placeholder="Product Name" required>
                                <input type="text" id="prodCategory" placeholder="Category" required>
                            </div>
                            <div class="form-row">
                                <select id="prodType">
                                    <option value="Physical">Physical Product</option>
                                    <option value="Digital">Digital Product</option>
                                </select>
                                <input type="number" id="prodPrice" step="0.01" min="1" placeholder="Price (Rs.)" required>
                                <input type="number" id="prodStock" min="1" value="10" placeholder="Stock" required>
                                <input type="number" id="prodWeight" step="0.1" min="0.1" value="0.5" placeholder="Weight (kg)">
                                <button type="submit">Add Product</button>
                            </div>
                        </form>
                    </div>
                </div>

                <div class="card">
                    <h3>Product Catalog & Inventory</h3>
                    <table>
                        <thead>
                            <tr>
                                <th>ID</th>
                                <th>Product Name</th>
                                <th>Category</th>
                                <th>Type</th>
                                <th>Price</th>
                                <th>Stock</th>
                                <th>Fulfillment Policy</th>
                            </tr>
                        </thead>
                        <tbody id="productsBody"></tbody>
                    </table>
                </div>

                <div class="card">
                    <h3>Order Fulfillment & Tracking</h3>
                    <table>
                        <thead>
                            <tr>
                                <th>Order ID</th>
                                <th>Customer</th>
                                <th>Product (Qty)</th>
                                <th>Subtotal + Ship</th>
                                <th>Grand Total</th>
                                <th>Status</th>
                                <th>Manage Order</th>
                            </tr>
                        </thead>
                        <tbody id="ordersBody"></tbody>
                    </table>
                </div>
            </div>

            <script>
                function showBanner(msg, isError) {
                    const b = document.getElementById('banner');
                    b.style.display = 'block';
                    b.style.background = isError ? '#fee2e2' : '#dcfce7';
                    b.style.color = isError ? '#991b1b' : '#166534';
                    b.innerText = msg;
                }

                async function refreshStore() {
                    const [prodRes, ordRes] = await Promise.all([
                        fetch('/api/products'),
                        fetch('/api/orders')
                    ]);
                    const products = await prodRes.json();
                    const orders = await ordRes.json();

                    document.getElementById('statProducts').innerText = products.length;
                    document.getElementById('statOrders').innerText = orders.length;
                    const rev = orders.filter(o => o.status !== 'CANCELLED').reduce((s, o) => s + o.grandTotal, 0);
                    document.getElementById('statRevenue').innerText = 'Rs. ' + rev.toLocaleString('en-IN', {minimumFractionDigits: 2});

                    document.getElementById('orderProductId').innerHTML = products.map(p =>
                        `<option value="${p.productId}">${p.productId} - ${p.name} (Rs. ${p.price})</option>`
                    ).join('');

                    document.getElementById('productsBody').innerHTML = products.map(p => `
                        <tr>
                            <td><strong>${p.productId}</strong></td>
                            <td>${p.name}</td>
                            <td>${p.category}</td>
                            <td>${p.type}</td>
                            <td>Rs. ${p.price.toFixed(2)}</td>
                            <td><strong>${p.type === 'Digital' ? 'Unlimited' : p.stock}</strong></td>
                            <td>${p.fulfillment}</td>
                        </tr>
                    `).join('');

                    document.getElementById('ordersBody').innerHTML = orders.map(o => `
                        <tr>
                            <td><strong>${o.orderId}</strong></td>
                            <td>${o.customerName}</td>
                            <td>${o.productName} (x${o.quantity})</td>
                            <td>Rs. ${o.itemTotal.toFixed(2)} + Rs. ${o.shippingFee.toFixed(2)}</td>
                            <td><strong>Rs. ${o.grandTotal.toFixed(2)}</strong></td>
                            <td><span class="badge ${o.status}">${o.status}</span></td>
                            <td>
                                ${o.status === 'PLACED' ? `<button class="btn-sm btn-ship" onclick="changeStatus('${o.orderId}', 'SHIPPED')">Ship</button>` : ''}
                                ${o.status === 'SHIPPED' ? `<button class="btn-sm btn-deliv" onclick="changeStatus('${o.orderId}', 'DELIVERED')">Deliver</button>` : ''}
                                ${o.status !== 'CANCELLED' && o.status !== 'DELIVERED' ? `<button class="btn-sm btn-cancel" onclick="changeStatus('${o.orderId}', 'CANCELLED')">Cancel</button>` : '-'}
                            </td>
                        </tr>
                    `).join('');
                }

                document.getElementById('orderForm').addEventListener('submit', async (e) => {
                    e.preventDefault();
                    const res = await fetch('/api/orders', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({
                            customerName: document.getElementById('customerName').value.trim(),
                            productId: document.getElementById('orderProductId').value,
                            quantity: parseInt(document.getElementById('orderQty').value, 10)
                        })
                    });
                    const data = await res.json();
                    if (res.ok) {
                        showBanner('Order ' + data.orderId + ' placed! Total: Rs. ' + data.grandTotal.toFixed(2), false);
                        e.target.reset();
                    } else {
                        showBanner(data.error, true);
                    }
                    refreshStore();
                });

                document.getElementById('productForm').addEventListener('submit', async (e) => {
                    e.preventDefault();
                    const res = await fetch('/api/products', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({
                            productId: document.getElementById('prodId').value.trim(),
                            name: document.getElementById('prodName').value.trim(),
                            category: document.getElementById('prodCategory').value.trim(),
                            type: document.getElementById('prodType').value,
                            price: parseFloat(document.getElementById('prodPrice').value),
                            stock: parseInt(document.getElementById('prodStock').value, 10),
                            weight: parseFloat(document.getElementById('prodWeight').value || '0.5')
                        })
                    });
                    const data = await res.json();
                    if (res.ok) {
                        showBanner('Product ' + data.productId + ' added to catalog!', false);
                        e.target.reset();
                    } else {
                        showBanner(data.error, true);
                    }
                    refreshStore();
                });

                async function changeStatus(orderId, status) {
                    const res = await fetch('/api/orders', {
                        method: 'PUT',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ orderId, status })
                    });
                    const data = await res.json();
                    if (res.ok) {
                        showBanner('Order ' + orderId + ' updated to ' + status + (status === 'CANCELLED' ? ' (stock restored).' : '.'), false);
                    } else {
                        showBanner(data.error, true);
                    }
                    refreshStore();
                }

                refreshStore();
            </script>
        </body>
        </html>
        """;
    }
}