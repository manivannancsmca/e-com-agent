import { createContext, useContext, useEffect, useState } from 'react';
import { MAX_QUANTITY_PER_PRODUCT } from '../constants.js';

// The shopping cart, shared with every component. Read it with:  const { items } = useCart();
// The cart lives only in the browser; the backend sees it when the customer places the order.
const CartContext = createContext(null);

const STORAGE_KEY = 'ecom.cart';

export function CartProvider({ children }) {
  // Each item: { sku, name, price, currency, quantity }. The price is only shown as an estimate.
  const [items, setItems] = useState(loadSavedCart);

  // Save the cart whenever it changes, so it survives a page refresh.
  useEffect(() => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(items));
  }, [items]);

  function addToCart(product, quantity) {
    setItems((currentItems) => {
      const existingItem = currentItems.find((item) => item.sku === product.sku);
      if (existingItem) {
        return currentItems.map((item) =>
          item.sku === product.sku
            ? { ...item, quantity: Math.min(item.quantity + quantity, MAX_QUANTITY_PER_PRODUCT) }
            : item,
        );
      }
      const newItem = {
        sku: product.sku,
        name: product.name,
        price: product.price,
        currency: product.currency,
        categoryCode: product.categoryCode, // only used to pick the product's picture
        quantity,
      };
      return [...currentItems, newItem];
    });
  }

  function updateQuantity(sku, quantity) {
    setItems((currentItems) =>
      currentItems.map((item) => (item.sku === sku ? { ...item, quantity } : item)),
    );
  }

  function removeFromCart(sku) {
    setItems((currentItems) => currentItems.filter((item) => item.sku !== sku));
  }

  function clearCart() {
    setItems([]);
  }

  const itemCount = items.reduce((total, item) => total + item.quantity, 0);

  const value = { items, itemCount, addToCart, updateQuantity, removeFromCart, clearCart };
  return <CartContext value={value}>{children}</CartContext>;
}

export function useCart() {
  return useContext(CartContext);
}

function loadSavedCart() {
  try {
    return JSON.parse(localStorage.getItem(STORAGE_KEY)) || [];
  } catch {
    return [];
  }
}
