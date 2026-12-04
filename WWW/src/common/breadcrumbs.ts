/** One entry of a page's breadcrumb trail, from the site root to the current page. */
export interface BreadcrumbsItem {
  label: string;
  /** Omitted on the last item, which represents the current page. */
  href?: string;
}
