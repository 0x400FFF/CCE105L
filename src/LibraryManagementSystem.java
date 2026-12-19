import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.awt.event.ActionListener;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.List;

// ======================= DOMAIN MODEL (no GUI code) =======================

class Book {
  final String isbn, title, author;
  final int year;
  int totalCopies, availableCopies;

  Book(String isbn, String title, String author, int year, int copies) {
    this.isbn = isbn;
    this.title = title;
    this.author = author;
    this.year = year;
    this.totalCopies = copies;
    this.availableCopies = copies;
  }
}

class Loan {
  final int id;
  final String memberId, isbn;
  final LocalDate due;

  Loan(int id, String memberId, String isbn, LocalDate due) {
    this.id = id;
    this.memberId = memberId;
    this.isbn = isbn;
    this.due = due;
  }
}

class LibraryModel {
  static final DateTimeFormatter DATE =
    DateTimeFormatter.ofPattern("MM/dd/uuuu").withResolverStyle(ResolverStyle.STRICT);
  static final int LOAN_DAYS = 14;

  // HashMap: ISBN -> book, average O(1) lookup
  private final HashMap<String, Book> books = new HashMap<>();

  // TreeMap: title word -> ISBNs of books with that word, sorted so prefixes form a range
  private final TreeMap<String, Set<String>> wordIndex = new TreeMap<>();

  // TreeMap: member ID -> name, kept in ID order
  private final TreeMap<String, String> members = new TreeMap<>();

  // HashMap: loan number -> loan, average O(1) lookup for returns
  private final HashMap<Integer, Loan> loansById = new HashMap<>();

  // HashMap: member ID -> number of active loans, O(1) check before removal
  private final HashMap<String, Integer> loanCounts = new HashMap<>();

  // TreeMap: due date -> LinkedList of loans due that day, earliest date first
  private final TreeMap<LocalDate, LinkedList<Loan>> loansByDue = new TreeMap<>();

  private int nextLoanId = 1;

  // ---------- books ----------
  // Returns true for a new book, false when copies were added to an existing ISBN.
  boolean addBook(String isbn, String title, String author, int year, int copies) {
    if (isbn.isEmpty() || title.isEmpty() || author.isEmpty())
      throw new IllegalArgumentException("ISBN, title and author are required.");
    if (copies <= 0)
      throw new IllegalArgumentException("Copies must be more than 0.");
    if (year < 0 || year > LocalDate.now().getYear() + 1)
      throw new IllegalArgumentException("Year is not valid.");

    Book existing = books.get(isbn);
    if (existing != null) {
      existing.totalCopies += copies;
      existing.availableCopies += copies;
      return false;
    }
    books.put(isbn, new Book(isbn, title, author, year, copies));
    for (String word : title.toLowerCase().split("\\s+")) {
      wordIndex.computeIfAbsent(word, k -> new HashSet<>()).add(isbn);
    }
    return true;
  }

  Book findByIsbn(String isbn) {
    return books.get(isbn);
  }

  Collection<Book> allBooks() {
    return books.values();
  }

  // Each typed word must be the start of some word in the title.
  List<Book> searchTitle(String query) {
    String[] tokens = query.trim().toLowerCase().split("\\s+");
    Set<String> result = null;
    for (String t : tokens) {
      // all index words from t up to (but not including) t followed by the largest character
      Set<String> matches = new HashSet<>();
      for (Set<String> isbns : wordIndex.subMap(t, true, t + '\uffff', false).values()) {
        matches.addAll(isbns);
      }
      if (result == null) result = matches;
      else result.retainAll(matches);
    }
    List<Book> out = new ArrayList<>();
    if (result != null) {
      for (String isbn : result) out.add(books.get(isbn));
    }
    out.sort(Comparator.comparing((Book b) -> b.title));
    return out;
  }

  // ---------- members ----------
  void addMember(String id, String name) {
    id = id.trim().toUpperCase();
    name = name.trim();
    if (id.isEmpty() || name.isEmpty())
      throw new IllegalArgumentException("Member ID and name are required.");
    if (members.containsKey(id))
      throw new IllegalArgumentException("Member ID already exists.");
    members.put(id, name);
  }

  void removeMember(String id) {
    if (!members.containsKey(id))
      throw new IllegalArgumentException("Unknown member.");
    if (activeLoanCount(id) > 0)
      throw new IllegalStateException("Member still has borrowed books.");
    members.remove(id);
  }

  Map<String, String> allMembers() {
    return Collections.unmodifiableMap(members);
  }

  int activeLoanCount(String memberId) {
    return loanCounts.getOrDefault(memberId, 0);
  }

  // ---------- loans ----------
  Loan borrow(String memberId, String isbn, LocalDate due, LocalDate today) {
    if (!members.containsKey(memberId))
      throw new IllegalArgumentException("Unknown member.");
    Book book = books.get(isbn);
    if (book == null)
      throw new IllegalArgumentException("Unknown book.");
    if (!due.isAfter(today))
      throw new IllegalArgumentException("Due date must be after today.");
    if (book.availableCopies <= 0)
      throw new IllegalStateException("No copies available.");

    book.availableCopies--;
    Loan loan = new Loan(nextLoanId++, memberId, isbn, due);
    loansById.put(loan.id, loan);
    loanCounts.merge(memberId, 1, Integer::sum);
    loansByDue.computeIfAbsent(due, k -> new LinkedList<>()).add(loan);
    return loan;
  }

  void returnLoan(int loanId) {
    Loan loan = loansById.remove(loanId);
    if (loan == null)
      throw new IllegalArgumentException("Loan not found.");

    LinkedList<Loan> sameDay = loansByDue.get(loan.due);
    sameDay.remove(loan);
    if (sameDay.isEmpty()) loansByDue.remove(loan.due);

    loanCounts.computeIfPresent(loan.memberId, (k, v) -> v == 1 ? null : v - 1);
    books.get(loan.isbn).availableCopies++;
  }

  // All active loans, earliest due date first.
  List<Loan> activeLoans() {
    List<Loan> out = new ArrayList<>();
    for (LinkedList<Loan> sameDay : loansByDue.values()) out.addAll(sameDay);
    return out;
  }

  // Loans due strictly before today.
  List<Loan> overdueLoans(LocalDate today) {
    List<Loan> out = new ArrayList<>();
    for (LinkedList<Loan> sameDay : loansByDue.headMap(today).values()) out.addAll(sameDay);
    return out;
  }
}

// ======================= GRAPHICAL USER INTERFACE =======================

public class LibraryManagementSystem extends JFrame {

  static final Color NAVY = new Color(20, 42, 78);
  static final Color LIGHT_BG = new Color(242, 244, 250);
  static final Color GREEN = new Color(221, 239, 201);
  static final Color RED = new Color(248, 215, 218);
  static final Font NORMAL = new Font("SansSerif", Font.PLAIN, 14);
  static final Font BOLD = new Font("SansSerif", Font.BOLD, 14);

  private final LibraryModel lib = new LibraryModel();
  private final CardLayout cards = new CardLayout();
  private final JPanel content = new JPanel(cards);

  // Add Book page
  private final JTextField tfIsbn = new JTextField(), tfTitle = new JTextField(),
  tfAuthor = new JTextField(), tfYear = new JTextField(), tfCopies = new JTextField();
  private final JLabel lblAddStatus = statusLabel();

  // Search page
  private final JComboBox<String> cbSearchBy = new JComboBox<>(new String[] {"ISBN", "Title"});
  private final JTextField tfQuery = new JTextField(18);
  private final DefaultTableModel searchModel = readOnly(
      new String[] {"ISBN", "Title", "Author", "Year", "Available / Total"});
  private final JLabel lblSearchStatus = statusLabel();

  // Members page
  private final JTextField tfMemberId = new JTextField(8), tfMemberName = new JTextField(14);
  private final DefaultTableModel membersModel = readOnly(
      new String[] {"Member ID", "Name", "Active Loans"});
  private final JTable membersTable = new JTable(membersModel);
  private final JLabel lblMemberStatus = statusLabel();

  // Borrow page
  private final JComboBox<Option> cbMember = new JComboBox<>();
  private final JComboBox<Option> cbBook = new JComboBox<>();
  private final JTextField tfDue = new JTextField();
  private final JLabel lblBorrowStatus = statusLabel();

  // Return page (currently borrowed books)
  private final DefaultTableModel loansModel = readOnly(
      new String[] {"Loan #", "Member", "ISBN", "Title", "Due Date", "Status"});
  private final JTable loansTable = new JTable(loansModel) {
    @Override
    public Component prepareRenderer(TableCellRenderer r, int row, int col) {
      Component c = super.prepareRenderer(r, row, col);
      if (!isRowSelected(row)) {
        c.setBackground("OVERDUE".equals(getValueAt(row, 5)) ? RED : Color.WHITE);
      }
      return c;
    }
  };
  private final JLabel lblReturnStatus = statusLabel();

  public LibraryManagementSystem() {
    super("Library Management System");
    setLayout(new BorderLayout());

    add(makeSidebar(), BorderLayout.WEST);

    content.add(makeMenuPage(), "menu");
    content.add(makeAddPage(), "add");
    content.add(makeSearchPage(), "search");
    content.add(makeMembersPage(), "members");
    content.add(makeBorrowPage(), "borrow");
    content.add(makeReturnPage(), "return");
    add(content, BorderLayout.CENTER);

    setDefaultCloseOperation(EXIT_ON_CLOSE);
    setSize(1000, 600);
    setLocationRelativeTo(null);
    showPage("menu");
  }

  // ---------- navigation and shared layout ----------
  private void showPage(String name) {
    cards.show(content, name);
  }

  private JPanel makeSidebar() {
    JPanel side = new JPanel(new GridLayout(5, 1));
    side.setBackground(NAVY);
    side.setPreferredSize(new Dimension(200, 0));
    String[] lines = {"", "Library", "Management", "System", ""};
    for (String line : lines) {
      JLabel l = new JLabel(line, SwingConstants.CENTER);
      l.setForeground(Color.WHITE);
      l.setFont(new Font("SansSerif", Font.BOLD, 22));
      side.add(l);
    }
    return side;
  }

  // Wraps a body with a navy title bar and a Back to Menu button
  private JPanel makePage(String title, JComponent body) {
    JPanel page = new JPanel(new BorderLayout(0, 10));
    page.setBackground(LIGHT_BG);

    JLabel header = new JLabel("  " + title);
    header.setOpaque(true);
    header.setBackground(NAVY);
    header.setForeground(Color.WHITE);
    header.setFont(new Font("SansSerif", Font.BOLD, 22));
    header.setPreferredSize(new Dimension(100, 50));

    JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEFT));
    bottom.setOpaque(false);
    bottom.add(button("Back to Menu", Color.GRAY, e -> showPage("menu")));

    page.add(header, BorderLayout.NORTH);
    page.add(body, BorderLayout.CENTER);
    page.add(bottom, BorderLayout.SOUTH);
    return page;
  }

  private JButton button(String text, Color color, ActionListener listener) {
    JButton b = new JButton(text);
    b.setBackground(color);
    b.setForeground(Color.WHITE);
    b.setFont(BOLD);
    b.setOpaque(true);
    b.setFocusPainted(false);
    b.addActionListener(listener);
    return b;
  }

  private static JLabel statusLabel() {
    JLabel l = new JLabel();
    l.setOpaque(true);
    l.setFont(NORMAL);
    l.setVisible(false);
    return l;
  }

  private static void showStatus(JLabel label, String message, boolean ok) {
    label.setText("  " + message);
    label.setBackground(ok ? GREEN : RED);
    label.setVisible(true);
  }

  private static void addRow(JPanel form, String text, JComponent field) {
    JLabel label = new JLabel(text);
    label.setFont(NORMAL);
    field.setFont(NORMAL);
    form.add(label);
    form.add(field);
  }

  // ---------- Figure 1: Main Menu ----------
  private JPanel makeMenuPage() {
    JPanel page = new JPanel(new GridBagLayout());
    page.setBackground(LIGHT_BG);

    JPanel box = new JPanel(new GridLayout(8, 1, 0, 8));
    box.setOpaque(false);

    JLabel title = new JLabel("Welcome to the Library!", SwingConstants.CENTER);
    title.setFont(new Font("SansSerif", Font.BOLD, 28));
    JLabel sub = new JLabel("Choose an option:", SwingConstants.CENTER);
    sub.setFont(NORMAL);

    box.add(title);
    box.add(sub);
    box.add(button("+   Add Book", NAVY, e -> {
      lblAddStatus.setVisible(false);
      showPage("add");
    }));
    box.add(button("Search Book", NAVY, e -> {
      lblSearchStatus.setVisible(false);
      searchModel.setRowCount(0);
      showPage("search");
    }));
    box.add(button("Manage Members", NAVY, e -> {
      lblMemberStatus.setVisible(false);
      refreshMembers();
      showPage("members");
    }));
    box.add(button("Borrow Book", NAVY, e -> {
      lblBorrowStatus.setVisible(false);
      refreshPickers();
      tfDue.setText(defaultDue());
      showPage("borrow");
    }));
    box.add(button("Return Book", NAVY, e -> {
      lblReturnStatus.setVisible(false);
      refreshLoans();
      showPage("return");
    }));
    box.add(button("Exit", NAVY, e -> System.exit(0)));

    page.add(box);
    return page;
  }

  // ---------- Figure 2: Add Book ----------
  private JPanel makeAddPage() {
    JPanel form = new JPanel(new GridLayout(5, 2, 10, 10));
    form.setOpaque(false);
    addRow(form, "ISBN:", tfIsbn);
    addRow(form, "Title:", tfTitle);
    addRow(form, "Author:", tfAuthor);
    addRow(form, "Year:", tfYear);
    addRow(form, "Copies:", tfCopies);

    JPanel buttons = new JPanel(new FlowLayout());
    buttons.setOpaque(false);
    buttons.add(button("Add Book", NAVY, e -> addBook()));
    buttons.add(button("Clear", Color.GRAY, e -> {
      clear(tfIsbn, tfTitle, tfAuthor, tfYear, tfCopies);
      lblAddStatus.setVisible(false);
    }));

    JPanel body = new JPanel(new BorderLayout(0, 10));
    body.setOpaque(false);
    body.add(form, BorderLayout.NORTH);
    body.add(buttons, BorderLayout.CENTER);
    body.add(lblAddStatus, BorderLayout.SOUTH);
    return makePage("Add New Book", body);
  }

  // ---------- Figure 3: Search Book ----------
  private JPanel makeSearchPage() {
    JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
    bar.setOpaque(false);
    bar.add(new JLabel("Search by:"));
    bar.add(cbSearchBy);
    bar.add(tfQuery);
    bar.add(button("Search", NAVY, e -> searchBook()));
    tfQuery.addActionListener(e -> searchBook()); // Enter also searches

    JPanel body = new JPanel(new BorderLayout(0, 10));
    body.setOpaque(false);
    body.add(bar, BorderLayout.NORTH);
    body.add(new JScrollPane(new JTable(searchModel)), BorderLayout.CENTER);
    body.add(lblSearchStatus, BorderLayout.SOUTH);
    return makePage("Search Book", body);
  }

  // ---------- Manage Members ----------
  private JPanel makeMembersPage() {
    JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
    bar.setOpaque(false);
    bar.add(new JLabel("ID:"));
    bar.add(tfMemberId);
    bar.add(new JLabel("Name:"));
    bar.add(tfMemberName);
    bar.add(button("Add Member", NAVY, e -> addMember()));
    bar.add(button("Remove Selected", Color.GRAY, e -> removeMember()));

    JPanel body = new JPanel(new BorderLayout(0, 10));
    body.setOpaque(false);
    body.add(bar, BorderLayout.NORTH);
    body.add(new JScrollPane(membersTable), BorderLayout.CENTER);
    body.add(lblMemberStatus, BorderLayout.SOUTH);
    return makePage("Manage Members", body);
  }

  // ---------- Figure 4: Borrow Book ----------
  private JPanel makeBorrowPage() {
    JPanel form = new JPanel(new GridLayout(3, 2, 10, 10));
    form.setOpaque(false);
    addRow(form, "Member ID:", cbMember);
    addRow(form, "ISBN:", cbBook);
    addRow(form, "Due Date (MM/dd/yyyy):", tfDue);

    JPanel buttons = new JPanel(new FlowLayout());
    buttons.setOpaque(false);
    buttons.add(button("Borrow Book", NAVY, e -> borrow()));
    buttons.add(button("View Borrowed", Color.GRAY, e -> {
      lblReturnStatus.setVisible(false);
      refreshLoans();
      showPage("return");
    }));

    JPanel body = new JPanel(new BorderLayout(0, 10));
    body.setOpaque(false);
    body.add(form, BorderLayout.NORTH);
    body.add(buttons, BorderLayout.CENTER);
    body.add(lblBorrowStatus, BorderLayout.SOUTH);
    return makePage("Borrow Book", body);
  }

  // ---------- Figure 5: Currently Borrowed Books ----------
  private JPanel makeReturnPage() {
    JPanel buttons = new JPanel(new FlowLayout());
    buttons.setOpaque(false);
    buttons.add(button("Return Book", NAVY, e -> returnSelected()));

    JPanel south = new JPanel(new BorderLayout(0, 10));
    south.setOpaque(false);
    south.add(buttons, BorderLayout.NORTH);
    south.add(lblReturnStatus, BorderLayout.SOUTH);

    JPanel body = new JPanel(new BorderLayout(0, 10));
    body.setOpaque(false);
    body.add(new JScrollPane(loansTable), BorderLayout.CENTER);
    body.add(south, BorderLayout.SOUTH);
    return makePage("Currently Borrowed Books", body);
  }

  // ---------- refresh ----------
  private void refreshAll() {
    refreshMembers();
    refreshPickers();
    refreshLoans();
  }

  private void refreshMembers() {
    membersModel.setRowCount(0);
    for (Map.Entry<String, String> e : lib.allMembers().entrySet()) {
      membersModel.addRow(new Object[] {e.getKey(), e.getValue(),
                                        lib.activeLoanCount(e.getKey())
                                       });
    }
  }

  private void refreshPickers() {
    List<Option> ms = new ArrayList<>();
    for (Map.Entry<String, String> e : lib.allMembers().entrySet()) {
      ms.add(new Option(e.getKey(), e.getKey() + " - " + e.getValue()));
    }
    cbMember.setModel(new DefaultComboBoxModel<>(ms.toArray(new Option[0])));

    List<Book> avail = new ArrayList<>();
    for (Book b : lib.allBooks()) if (b.availableCopies > 0) avail.add(b);
    avail.sort(Comparator.comparing((Book b) -> b.title));
    List<Option> bs = new ArrayList<>();
    for (Book b : avail) {
      bs.add(new Option(b.isbn, b.title + " (" + b.availableCopies + " left)"));
    }
    cbBook.setModel(new DefaultComboBoxModel<>(bs.toArray(new Option[0])));
  }

  private void refreshLoans() {
    LocalDate today = LocalDate.now();
    Set<Loan> overdue = new HashSet<>(lib.overdueLoans(today));
    loansModel.setRowCount(0);
    for (Loan l : lib.activeLoans()) {
      Book b = lib.findByIsbn(l.isbn);
      loansModel.addRow(new Object[] {
                          l.id,
                          l.memberId + " - " + lib.allMembers().get(l.memberId),
                          l.isbn,
                          b.title,
                          l.due.format(LibraryModel.DATE),
                          overdue.contains(l) ? "OVERDUE" : "On time"
                        });
    }
  }

  // ---------- actions ----------
  private void addBook() {
    try {
      boolean isNew = lib.addBook(tfIsbn.getText().trim(), tfTitle.getText().trim(),
                                  tfAuthor.getText().trim(), whole(tfYear, "Year"), whole(tfCopies, "Copies"));
      clear(tfIsbn, tfTitle, tfAuthor, tfYear, tfCopies);
      showStatus(lblAddStatus,
                 isNew ? "Book added successfully!" : "ISBN already exists - copies added.", true);
    } catch (IllegalArgumentException ex) {
      showStatus(lblAddStatus, ex.getMessage(), false);
    }
  }

  private void searchBook() {
    String query = tfQuery.getText().trim();
    lblSearchStatus.setVisible(false);
    searchModel.setRowCount(0);

    if (query.isEmpty()) {
      showStatus(lblSearchStatus, "Enter something to search for.", false);
      return;
    }

    List<Book> rows;
    if ("ISBN".equals(cbSearchBy.getSelectedItem())) {
      Book b = lib.findByIsbn(query);
      rows = b == null ? Collections.emptyList() : Collections.singletonList(b);
    } else {
      rows = lib.searchTitle(query);
    }

    if (rows.isEmpty()) {
      showStatus(lblSearchStatus, "No book found.", false);
      return;
    }
    for (Book b : rows) {
      searchModel.addRow(new Object[] {b.isbn, b.title, b.author, b.year,
                                       b.availableCopies + " / " + b.totalCopies
                                      });
    }
  }

  private void addMember() {
    try {
      lib.addMember(tfMemberId.getText(), tfMemberName.getText());
      clear(tfMemberId, tfMemberName);
      refreshAll();
      showStatus(lblMemberStatus, "Member added successfully!", true);
    } catch (IllegalArgumentException ex) {
      showStatus(lblMemberStatus, ex.getMessage(), false);
    }
  }

  private void removeMember() {
    int row = membersTable.getSelectedRow();
    if (row < 0) {
      showStatus(lblMemberStatus, "Select a member first.", false);
      return;
    }
    try {
      lib.removeMember((String) membersModel.getValueAt(row, 0));
      refreshAll();
      showStatus(lblMemberStatus, "Member removed.", true);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      showStatus(lblMemberStatus, ex.getMessage(), false);
    }
  }

  private void borrow() {
    Option m = (Option) cbMember.getSelectedItem();
    Option b = (Option) cbBook.getSelectedItem();
    lblBorrowStatus.setVisible(false);
    if (m == null || b == null) {
      showStatus(lblBorrowStatus, "Add a member and make sure a book has copies left.", false);
      return;
    }
    try {
      LocalDate due = LocalDate.parse(tfDue.getText().trim(), LibraryModel.DATE);
      lib.borrow(m.key, b.key, due, LocalDate.now());
      tfDue.setText(defaultDue());
      refreshAll();
      showStatus(lblBorrowStatus, "Book borrowed successfully!", true);
    } catch (DateTimeParseException ex) {
      showStatus(lblBorrowStatus,
                 "Due date must look like " + defaultDue() + " (MM/dd/yyyy).", false);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      showStatus(lblBorrowStatus, ex.getMessage(), false);
    }
  }

  private void returnSelected() {
    int row = loansTable.getSelectedRow();
    if (row < 0) {
      showStatus(lblReturnStatus, "Select a borrowed book first.", false);
      return;
    }
    try {
      lib.returnLoan((Integer) loansModel.getValueAt(row, 0)); // loan ID, not row position
      refreshAll();
      showStatus(lblReturnStatus, "Book returned successfully!", true);
    } catch (IllegalArgumentException ex) {
      showStatus(lblReturnStatus, ex.getMessage(), false);
    }
  }

  // ---------- helpers ----------
  private static int whole(JTextField f, String label) {
    try {
      return Integer.parseInt(f.getText().trim());
    } catch (NumberFormatException ex) {
      throw new IllegalArgumentException(label + " must be a whole number.");
    }
  }

  private static String defaultDue() {
    return LocalDate.now().plusDays(LibraryModel.LOAN_DAYS).format(LibraryModel.DATE);
  }

  private static DefaultTableModel readOnly(String[] columns) {
    return new DefaultTableModel(columns, 0) {
      @Override
      public boolean isCellEditable(int row, int col) {
        return false;
      }
    };
  }

  private static void clear(JTextField... fields) {
    for (JTextField f : fields) f.setText("");
  }

  // A combo box entry: stores a key (ID or ISBN) and shows a label.
  static class Option {
    final String key, label;
    Option(String key, String label) {
      this.key = key;
      this.label = label;
    }
    @Override public String toString() {
      return label;
    }
  }

  public static void main(String[] args) {
    try {
      UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
    } catch (Exception ignored) {
      // keep the default look
    }
    SwingUtilities.invokeLater(() -> new LibraryManagementSystem().setVisible(true));
  }
}
